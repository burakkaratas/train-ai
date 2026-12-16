package com.ticketing.event.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.event.application.port.in.EventCommands.CreateEventCommand;
import com.ticketing.event.application.port.in.EventQueries.EventPage;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventStatus;
import com.ticketing.event.domain.Requester;
import com.ticketing.platform.concurrency.ExpectedVersion;
import com.ticketing.platform.error.BusinessException;
import com.ticketing.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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

    final EventService service = new EventService(new InMemoryEventRepository(), Clock.fixed(NOW, ZoneOffset.UTC));

    Event create(String name, Requester organizer) {
        return service.create(new CreateEventCommand(name, "Ankara", NOW.plus(Duration.ofDays(10)), 100), organizer);
    }

    @Test
    void createdEventIsStoredAsDraftOwnedByTheCreator() {
        Event created = create("Konser", ORHAN);

        assertThat(service.get(created.id(), ORHAN)).isEqualTo(created);
        assertThat(created.status()).isEqualTo(EventStatus.DRAFT);
        assertThat(created.organizerId()).isEqualTo(ORHAN.asOrganizer());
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
    }

    /** Sıra: önce görünürlük. Başkasının taslağında sürüm denetlenmez; 412 taslağın varlığını sızdırırdı. */
    @Test
    void invisibleEventIsNotFoundWhateverTheVersion() {
        EventId id = create("Konser", ORHAN).id();

        assertRejected(
                () -> service.publish(id, ExpectedVersion.oneOf(Set.of(7L)), ZEYNEP), Reason.NOT_FOUND, "EVT-BUS-0001");
    }

    @Test
    void commandsAreApplied() {
        EventId id = create("Konser", ORHAN).id();

        service.publish(id, ANY, ORHAN);
        Event cancelled = service.cancel(id, ANY, ORHAN);

        assertThat(cancelled.status()).isEqualTo(EventStatus.CANCELLED);
        assertThat(service.get(id, ORHAN)).isEqualTo(cancelled);
    }

    @Test
    void unknownEventIsReported() {
        assertRejected(() -> service.publish(EventId.newId(0), ANY, ORHAN), Reason.NOT_FOUND, "EVT-BUS-0001");
    }

    /** Başkasının taslağı yok gibidir (404); yayınlanmış ama başkasının etkinliği reddedilir (403). */
    @Test
    void foreignDraftIsNotFoundButForeignPublishedEventIsForbidden() {
        EventId id = create("Konser", ORHAN).id();

        assertRejected(() -> service.get(id, ZEYNEP), Reason.NOT_FOUND, "EVT-BUS-0001");
        assertRejected(() -> service.publish(id, ANY, ZEYNEP), Reason.NOT_FOUND, "EVT-BUS-0001");

        service.publish(id, ANY, ORHAN);

        assertThat(service.get(id, ZEYNEP).status()).isEqualTo(EventStatus.PUBLISHED);
        assertRejected(() -> service.cancel(id, ANY, ZEYNEP), Reason.ACCESS_DENIED, "EVT-BUS-0004");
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
}
