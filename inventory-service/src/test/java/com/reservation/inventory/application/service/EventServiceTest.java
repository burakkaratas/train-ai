package com.reservation.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.reservation.inventory.application.port.in.EventCommands.CreateEventCommand;
import com.reservation.inventory.application.port.in.EventQueries.EventPage;
import com.reservation.inventory.application.port.in.EventQueries.SectionSlots;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventCancelled;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SectionPrice;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.SlotStatus;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/**
 * Use case testi: gerçek servis + bellek içi depo ({@link InMemoryEventRepository}, fake) + sabit saat. Mockito yok: davranışı test ediyoruz,
 * hangi metodun çağrıldığını değil. Hexagonal yapının faydası: çıkış portu kolayca bir sahtesiyle değiştirilir.
 */
class EventServiceTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    static final Requester ORHAN = Requester.user(UUID.fromString("11111111-1111-4111-8111-111111111111"));
    static final Requester ZEYNEP = Requester.user(UUID.fromString("22222222-2222-4222-8222-222222222222"));
    static final Requester AYSE = Requester.user(UUID.fromString("44444444-4444-4444-8444-444444444444"));

    /** If-Match yok: komut güncel hâle uygulanır. */
    static final ExpectedVersion ANY = ExpectedVersion.any();

    static void assertRejected(ThrowingCallable call, Reason reason, String code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class, rejected -> {
            assertThat(rejected.reason()).isEqualTo(reason);
            assertThat(rejected.code()).isEqualTo(code);
        });
    }

    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    final InMemoryResourceRepository resources = new InMemoryResourceRepository();
    final InMemoryEventRepository events = new InMemoryEventRepository();
    final InMemoryResourceOccupancy occupancy = new InMemoryResourceOccupancy(events);
    final RecordingCatalogEvents catalog = new RecordingCatalogEvents();
    final ResourceService resourceService = new ResourceService(resources, occupancy, catalog, clock);
    final InMemoryEventSlotRepository eventSlots = new InMemoryEventSlotRepository(resources);
    final InMemorySlotHoldStore holds = new InMemorySlotHoldStore(clock);
    /** Yayınlanan uygulama olayları (ADR-0043): {@code ApplicationEventPublisher} tek metotlu, sahte sınıf gerekmez. */
    final List<Object> applicationEvents = new ArrayList<>();

    final EventService service = new EventService(
            events,
            resources,
            eventSlots,
            new InMemoryEventPoolRepository(resources),
            occupancy,
            holds,
            applicationEvents::add,
            catalog,
            clock);

    /** Kaynak: A bölümü 2 sıra (3 + 2 slot), B bölümü 1 sıra (4). */
    Resource resource(Requester owner) {
        return resourceService.define(
                new DefineResourceCommand(
                        "Ankara Arena",
                        List.of(
                                new Section(new SectionCode("A"), List.of(new SlotRow("1", 3), new SlotRow("2", 2))),
                                new Section(new SectionCode("B"), List.of(new SlotRow("1", 4)))),
                        Duration.ofMinutes(30),
                        null),
                owner);
    }

    Event create(String name, Requester provider) {
        return create(name, provider, resource(provider).id());
    }

    Event create(String name, Requester provider, ResourceId resource) {
        return service.create(
                new CreateEventCommand(
                        name,
                        resource,
                        NOW.plus(Duration.ofDays(10)),
                        NOW.plus(Duration.ofDays(10)).plus(Duration.ofHours(2)),
                        List.of(price("A"), price("B"))),
                provider);
    }

    static SectionPrice price(String section) {
        return new SectionPrice(new SectionCode(section), Money.of(new BigDecimal("100"), "TRY"));
    }

    @Test
    void createdEventIsStoredAsDraftOwnedByTheCreator() {
        Event created = create("Konser", ORHAN);

        assertThat(service.get(created.id(), ORHAN)).isEqualTo(created);
        assertThat(created.status()).isEqualTo(EventStatus.DRAFT);
        assertThat(created.providerId()).isEqualTo(ORHAN.asProvider());
    }

    /** Sürüm her kaydedilen değişiklikte bir artar; yanıttaki ETag budur (ADR-0028). */
    @Test
    void everyChangeIsANewVersion() {
        Event created = create("Konser", ORHAN);
        assertThat(created.version()).isZero();

        Event published = service.publish(created.id(), ExpectedVersion.oneOf(Set.of(0L)), ORHAN);
        Event rescheduled = service.reschedule(
                created.id(), NOW.plus(Duration.ofDays(20)), ExpectedVersion.oneOf(Set.of(1L)), ORHAN);

        assertThat(published.version()).isEqualTo(1);
        assertThat(rescheduled.version()).isEqualTo(2);
        assertThat(service.get(created.id(), ORHAN).version()).isEqualTo(2);
    }

    /**
     * Katalog olayı (ADR-0083) yayın, erteleme ve iptalde, değişiklikten sonraki sürümle. Taslak olay yazmaz: taslağın
     * ertelenmesi ve oluşturulması sessiz; reddedilen komut da (çakışma) olay yazmaz.
     */
    @Test
    void catalogChangesArePublishedWithTheNewVersion() {
        ResourceId hall = resource(ORHAN).id();
        Instant start = NOW.plus(Duration.ofDays(10));
        EventId concert = createAt(hall, start, 2).id();
        EventId clash = createAt(hall, start, 2).id();
        service.reschedule(concert, start.plus(Duration.ofHours(1)), ANY, ORHAN);

        service.publish(concert, ANY, ORHAN);
        service.reschedule(concert, start.plus(Duration.ofHours(2)), ANY, ORHAN);
        assertRejected(() -> service.publish(clash, ANY, ORHAN), Reason.CONFLICT, "INV-BUS-0013");
        service.cancel(concert, ANY, ORHAN);

        assertThat(catalog.calls)
                .containsExactly(
                        "DEFINED " + hall.value(),
                        "PUBLISHED " + concert.value() + " 2 PUBLISHED",
                        "RESCHEDULED " + concert.value() + " 3 PUBLISHED",
                        "CANCELLED " + concert.value() + " 4 CANCELLED");
    }

    /** İstemci eski bir sürüme bakıyor: komut uygulanmaz, etkinlik değişmez. */
    @Test
    void staleVersionIsRejectedAndNothingChanges() {
        EventId id = create("Konser", ORHAN).id();
        service.publish(id, ANY, ORHAN);

        assertRejected(
                () -> service.cancel(id, ExpectedVersion.oneOf(Set.of(0L)), ORHAN),
                Reason.PRECONDITION_FAILED,
                "PLT-BUS-0002");
        assertThat(service.get(id, ORHAN).status()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(service.get(id, ORHAN).version()).isEqualTo(1);
        assertThat(applicationEvents).isEmpty();
    }

    /** Sıra: önce görünürlük. Başkasının taslağında sürüm denetlenmez; 412 taslağın varlığını sızdırırdı. */
    @Test
    void invisibleEventIsNotFoundWhateverTheVersion() {
        EventId id = create("Konser", ORHAN).id();

        assertRejected(
                () -> service.publish(id, ExpectedVersion.oneOf(Set.of(7L)), ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0001");
    }

    @Test
    void commandsAreApplied() {
        EventId id = create("Konser", ORHAN).id();

        service.publish(id, ANY, ORHAN);
        Event cancelled = service.cancel(id, ANY, ORHAN);

        assertThat(cancelled.status()).isEqualTo(EventStatus.CANCELLED);
        assertThat(service.get(id, ORHAN)).isEqualTo(cancelled);
        assertThat(applicationEvents).containsExactly(new EventCancelled(id));
    }

    @Test
    void unknownEventIsReported() {
        assertRejected(() -> service.publish(EventId.newId(0), ANY, ORHAN), Reason.NOT_FOUND, "INV-BUS-0001");
    }

    /** Başkasının taslağı yok gibidir (404); yayınlanmış ama başkasının etkinliği reddedilir (403). */
    @Test
    void foreignDraftIsNotFoundButForeignPublishedEventIsForbidden() {
        EventId id = create("Konser", ORHAN).id();

        assertRejected(() -> service.get(id, ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0001");
        assertRejected(() -> service.publish(id, ANY, ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0001");

        service.publish(id, ANY, ORHAN);

        assertThat(service.get(id, ZEYNEP).status()).isEqualTo(EventStatus.PUBLISHED);
        assertRejected(() -> service.cancel(id, ANY, ZEYNEP), Reason.ACCESS_DENIED, "INV-BUS-0004");
        assertThat(applicationEvents).isEmpty();
    }

    @Test
    void listIsPagedWithCursor() {
        for (int i = 1; i <= 5; i++) {
            create("Etkinlik " + i, ORHAN);
        }

        EventPage first = service.list(null, 2, ORHAN);
        EventPage second = service.list(first.next(), 2, ORHAN);
        EventPage last = service.list(second.next(), 2, ORHAN);

        assertThat(first.items()).hasSize(2);
        assertThat(second.items()).hasSize(2);
        assertThat(last.items()).hasSize(1);
        assertThat(last.next()).isNull();
        assertThat(first.items()).doesNotContainAnyElementsOf(second.items());
    }

    /** Tam bir sayfa kadar etkinlik: sonraki sayfa yok. Bir fazla okuma (limit+1) boş döner, imleç verilmez. */
    @Test
    void exactlyOneFullPageHasNoNextPage() {
        create("Etkinlik 1", ORHAN);
        create("Etkinlik 2", ORHAN);

        EventPage page = service.list(null, 2, ORHAN);

        assertThat(page.items()).hasSize(2);
        assertThat(page.next()).isNull();
    }

    /** Görünürlük filtresi sayfalamadan önce uygulanır: başkasının taslakları sayfada yer kaplamaz. */
    @Test
    void listShowsOnlyVisibleEventsAndKeepsPagesFull() {
        EventId published = create("Yayında", ORHAN).id();
        service.publish(published, ANY, ORHAN);
        for (int i = 1; i <= 3; i++) {
            create("Taslak " + i, ORHAN);
        }
        EventId zeynepsDraft = create("Zeynep'in taslağı", ZEYNEP).id();

        assertThat(service.list(null, 10, AYSE).items()).extracting(Event::id).containsExactly(published);
        assertThat(service.list(null, 10, ZEYNEP).items())
                .extracting(Event::id)
                // Sıra değil küme: sabit saatte kimlikler aynı milisaniyede üretilir ve UUID v7, aynı milisaniyedeki
                // kimliklerin sırasını rastgele bitlere bırakır (bkz. InMemoryEventRepository).
                .containsExactlyInAnyOrder(published, zeynepsDraft);
        assertThat(service.list(null, 2, ORHAN).items()).hasSize(2);
    }

    /** ADR-0098: kendi etkinlikleri her durumda; başkasının yayındaki etkinliği ve yöneticiye başkasınınki yok. */
    @Test
    void ownedListHasOnlyTheRequestersEventsInEveryStatus() {
        EventId draft = create("Taslak", ORHAN).id();
        EventId published = create("Yayında", ORHAN).id();
        service.publish(published, ANY, ORHAN);
        EventId cancelled = create("İptal", ORHAN).id();
        service.cancel(cancelled, ANY, ORHAN);
        EventId zeyneps = create("Zeynep", ZEYNEP).id();
        service.publish(zeyneps, ANY, ZEYNEP);

        assertThat(service.listOwned(null, 10, ORHAN).items())
                .extracting(Event::id)
                .containsExactlyInAnyOrder(draft, published, cancelled);
        assertThat(service.listOwned(null, 10, Requester.administrator(AYSE.userId()))
                        .items())
                .isEmpty();
    }

    @Test
    void ownedListIsPagedBackwardsWithACursor() {
        for (int i = 1; i <= 3; i++) {
            create("Etkinlik " + i, ORHAN);
        }

        EventPage first = service.listOwned(null, 2, ORHAN);
        EventPage last = service.listOwned(first.next(), 2, ORHAN);

        assertThat(first.items()).hasSize(2);
        assertThat(first.next()).isEqualTo(first.items().getLast().id());
        assertThat(last.items()).hasSize(1).doesNotContainAnyElementsOf(first.items());
        assertThat(last.next()).isNull();
    }

    /** ADR-0031: slotlar yayınlanınca kaynağın düzeninden oluşur, bölüm bölüm okunur. */
    @Test
    void publishingCreatesTheSlotsFromTheResource() {
        EventId id = create("Konser", ORHAN).id();
        assertRejected(() -> service.slots(id, new SectionCode("A"), ORHAN), Reason.CONFLICT, "INV-BUS-0008");

        service.publish(id, ANY, ORHAN);
        SectionSlots a = service.slots(id, new SectionCode("A"), AYSE);

        assertThat(a.price()).isEqualTo(Money.of(new BigDecimal("100"), "TRY"));
        assertThat(a.slots())
                .extracting(slot -> slot.row() + "-" + slot.number())
                .containsExactly("1-1", "1-2", "1-3", "2-1", "2-2");
        assertThat(a.slots()).extracting(EventSlot::status).containsOnly(SlotStatus.AVAILABLE);
        assertThat(service.slots(id, new SectionCode("B"), AYSE).slots()).hasSize(4);
    }

    @Test
    void slotsOfAnUnknownSectionOrAnInvisibleEventAreNotListed() {
        EventId id = create("Konser", ORHAN).id();
        assertRejected(() -> service.slots(id, new SectionCode("A"), ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0001");

        service.publish(id, ANY, ORHAN);
        assertThatThrownBy(() -> service.slots(id, new SectionCode("C"), AYSE))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        invalid -> assertThat(invalid.code()).isEqualTo("INV-VAL-0013"));
    }

    /** Kaynak yoksa 404; başkasının kaynağında etkinlik açılamaz (403). */
    @Test
    void theResourceMustExistAndBelongToTheProvider() {
        ResourceId orhans = resource(ORHAN).id();

        assertRejected(
                () -> create("Konser", ORHAN, new ResourceId(UUID.randomUUID())), Reason.NOT_FOUND, "INV-BUS-0006");
        assertRejected(() -> create("Konser", ZEYNEP, orhans), Reason.ACCESS_DENIED, "INV-BUS-0007");
        assertThat(create("Konser", ORHAN, orhans).resourceId()).isEqualTo(orhans);
    }
    /** Kaynakta {@code startsAt}'tan {@code hours} saat süren bir taslak. */
    Event createAt(ResourceId resource, Instant startsAt, long hours) {
        return service.create(
                new CreateEventCommand(
                        "Seans",
                        resource,
                        startsAt,
                        startsAt.plus(Duration.ofHours(hours)),
                        List.of(price("A"), price("B"))),
                ORHAN);
    }

    /**
     * ADR-0036: yayınlanmış etkinlik kaynağı kaplar; aralık etkinlik ve ardından kaynağın hazırlık süresi (30 dakika).
     * Hazırlık bitmeden başlayan etkinlik yayınlanamaz ve taslak kalır; tam bittiği anda başlayan yayınlanır.
     */
    @Test
    void anEventCannotBePublishedWhileTheResourceIsOccupied() {
        ResourceId hall = resource(ORHAN).id();
        Instant start = NOW.plus(Duration.ofDays(10));
        service.publish(createAt(hall, start, 2).id(), ANY, ORHAN);
        EventId tooEarly =
                createAt(hall, start.plus(Duration.ofMinutes(149)), 2).id();
        EventId justInTime =
                createAt(hall, start.plus(Duration.ofMinutes(150)), 2).id();
        EventId elsewhere = createAt(resource(ORHAN).id(), start, 2).id();

        assertRejected(() -> service.publish(tooEarly, ANY, ORHAN), Reason.CONFLICT, "INV-BUS-0013");
        assertThat(service.publish(justInTime, ANY, ORHAN).status()).isEqualTo(EventStatus.PUBLISHED);
        assertThat(service.publish(elsewhere, ANY, ORHAN).status())
                .as("başka kaynak: aynı saat serbest")
                .isEqualTo(EventStatus.PUBLISHED);
    }

    /** Taslak kaynağı kaplamaz: aynı saatte istenen kadar taslak olur, yayınlanan ilki kazanır. */
    @Test
    void draftsDoNotOccupyTheResource() {
        ResourceId hall = resource(ORHAN).id();
        Instant start = NOW.plus(Duration.ofDays(10));
        EventId first = createAt(hall, start, 2).id();
        EventId second = createAt(hall, start, 2).id();

        assertThat(resourceService.schedule(hall, start, start.plus(Duration.ofDays(1))))
                .isEmpty();
        service.publish(second, ANY, ORHAN);
        assertRejected(() -> service.publish(first, ANY, ORHAN), Reason.CONFLICT, "INV-BUS-0013");
    }

    /** İptal edilen etkinlik kaynağı bırakır. */
    @Test
    void cancellingReleasesTheResource() {
        ResourceId hall = resource(ORHAN).id();
        Instant start = NOW.plus(Duration.ofDays(10));
        EventId cancelled = createAt(hall, start, 2).id();
        EventId next = createAt(hall, start, 2).id();
        service.publish(cancelled, ANY, ORHAN);

        service.cancel(cancelled, ANY, ORHAN);

        assertThat(service.publish(next, ANY, ORHAN).status()).isEqualTo(EventStatus.PUBLISHED);
    }

    /**
     * Ertelenen yayınlanmış etkinlik eski aralığını bırakır, yenisini kaplar: kendi eski aralığıyla kesişmesi engel
     * değil. Başka etkinliğin aralığına ertelenemez.
     */
    @Test
    void reschedulingMovesTheOccupation() {
        ResourceId hall = resource(ORHAN).id();
        Instant start = NOW.plus(Duration.ofDays(10));
        EventId moved = createAt(hall, start, 2).id();
        EventId evening = createAt(hall, start.plus(Duration.ofHours(6)), 2).id();
        service.publish(moved, ANY, ORHAN);
        service.publish(evening, ANY, ORHAN);

        service.reschedule(moved, start.plus(Duration.ofHours(1)), ANY, ORHAN);

        assertThat(resourceService.schedule(hall, start, start.plus(Duration.ofDays(1))))
                .extracting(
                        occupation -> occupation.booked().start(),
                        occupation -> occupation.occupied().end())
                .containsExactly(
                        tuple(start.plus(Duration.ofHours(1)), start.plus(Duration.ofMinutes(210))),
                        tuple(start.plus(Duration.ofHours(6)), start.plus(Duration.ofMinutes(510))));
        assertRejected(
                () -> service.reschedule(moved, start.plus(Duration.ofHours(5)), ANY, ORHAN),
                Reason.CONFLICT,
                "INV-BUS-0013");
    }

    /** Program aralığı boş olamaz, 31 günden uzun olamaz; kaynak yoksa 404. */
    @Test
    void theScheduleWindowIsBounded() {
        ResourceId hall = resource(ORHAN).id();

        assertThatThrownBy(() -> resourceService.schedule(hall, NOW, NOW))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        invalid -> assertThat(invalid.code()).isEqualTo("INV-VAL-0026"));
        assertThatThrownBy(() -> resourceService.schedule(
                        hall, NOW, NOW.plus(Duration.ofDays(31).plusSeconds(1))))
                .isInstanceOf(ValidationException.class);
        assertThat(resourceService.schedule(hall, NOW, NOW.plus(Duration.ofDays(31))))
                .isEmpty();
        assertRejected(
                () -> resourceService.schedule(new ResourceId(UUID.randomUUID()), NOW, NOW.plus(Duration.ofDays(1))),
                Reason.NOT_FOUND,
                "INV-BUS-0006");
    }
}
