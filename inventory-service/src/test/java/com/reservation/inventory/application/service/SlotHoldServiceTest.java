package com.reservation.inventory.application.service;

import static com.reservation.inventory.application.service.EventServiceTest.ANY;
import static com.reservation.inventory.application.service.EventServiceTest.AYSE;
import static com.reservation.inventory.application.service.EventServiceTest.NOW;
import static com.reservation.inventory.application.service.EventServiceTest.ORHAN;
import static com.reservation.inventory.application.service.EventServiceTest.ZEYNEP;
import static com.reservation.inventory.application.service.EventServiceTest.assertRejected;
import static com.reservation.inventory.application.service.EventServiceTest.price;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.inventory.application.port.in.EventCommands.CreateEventCommand;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.HeldItems;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.SlotSale;
import com.reservation.inventory.domain.SlotStatus;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.error.ValidationException;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Slot tutma use case'i (ADR-0032): gerçek servis, bellek içi depolar, ileri alınabilen saat. Redis'in yerinde
 * {@link InMemorySlotHoldStore}; {@code down()} Redis'e ulaşılamıyormuş gibi yapar.
 */
class SlotHoldServiceTest {

    static final Duration TTL = Duration.ofMinutes(10);
    static final SectionCode A = new SectionCode("A");
    static final Requester ADA = Requester.administrator(UUID.fromString("33333333-3333-4333-8333-333333333333"));

    final MovableClock clock = new MovableClock(NOW);
    final InMemoryResourceRepository resources = new InMemoryResourceRepository();
    final InMemoryEventRepository events = new InMemoryEventRepository();
    final InMemoryResourceOccupancy occupancy = new InMemoryResourceOccupancy(events);
    final InMemoryEventSlotRepository eventSlots = new InMemoryEventSlotRepository(resources);
    final InMemorySlotHoldStore store = new InMemorySlotHoldStore(clock);
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();
    final HoldMetrics metrics = new HoldMetrics(openTelemetry);
    final EventService eventService = new EventService(
            events,
            resources,
            eventSlots,
            new InMemoryEventPoolRepository(resources),
            occupancy,
            store,
            event -> {},
            new RecordingCatalogEvents(),
            clock);
    final InMemoryMembershipRepository memberships = new InMemoryMembershipRepository();
    final InMemoryHoldQuota quota = new InMemoryHoldQuota(clock);
    final HoldProperties holds = new HoldProperties(TTL, Duration.ofMinutes(5), 20);
    final MemberHolds members = new MemberHolds(memberships, quota, holds);
    final SlotHoldService service = new SlotHoldService(events, eventSlots, store, clock, holds, metrics, members);

    Event event;

    /** Bölüm A: sıra 1 (3 slot), sıra 2 (2 slot). Bölüm B: sıra 1 (4 slot). Etkinlik 10 gün sonra. */
    @BeforeEach
    void publishedEvent() {
        event = create(ORHAN);
        eventService.publish(event.id(), ANY, ORHAN);
    }

    Event create(Requester provider) {
        var resource = new ResourceService(resources, occupancy, new RecordingCatalogEvents(), clock)
                .define(
                        new DefineResourceCommand(
                                "Ankara Arena",
                                List.of(
                                        new Section(A, List.of(new SlotRow("1", 3), new SlotRow("2", 2))),
                                        new Section(new SectionCode("B"), List.of(new SlotRow("1", 4)))),
                                Duration.ZERO,
                                null),
                        provider);
        return eventService.create(
                new CreateEventCommand(
                        "Konser",
                        resource.id(),
                        NOW.plus(Duration.ofDays(10)),
                        NOW.plus(Duration.ofDays(10)).plus(Duration.ofHours(2)),
                        List.of(price("A"), price("B"))),
                provider);
    }

    /** Bölüm A'nın slotları, sırasıyla. */
    List<EventSlot> slotsOfA() {
        return eventService.slots(event.id(), A, AYSE).slots();
    }

    SlotId slot(int index) {
        return slotsOfA().get(index).id();
    }

    List<SlotStatus> statuses() {
        return slotsOfA().stream().map(EventSlot::status).toList();
    }

    /** AYSE, ORHAN'ın üyesi; avantajı {@code validFor} kadar geçerli. */
    void join(MemberBenefits benefits, Duration validFor) {
        memberships.saveIfNewer(new Membership(
                UUID.randomUUID(),
                AYSE.userId(),
                ORHAN.asProvider(),
                1,
                benefits,
                clock.instant().plus(validFor)));
    }

    static final MemberBenefits GOLD = new MemberBenefits(10, Duration.ofDays(2), 21);

    /** Üyelik tutma ile onay arasında biter: teklif, satış ve tutma aynı tutar (ADR-0105). */
    @Test
    void theDiscountIsFixedWhenHeldEvenIfTheMembershipEnds() {
        Money list = SlotSale.priceOf(
                SlotHold.place(HoldId.newId(0), event, AYSE, List.of(slot(0), slot(1)), NOW, TTL), event, slotsOfA());
        join(GOLD, Duration.ofMinutes(1));

        SlotHold hold = service.hold(event.id(), List.of(slot(0), slot(1)), AYSE);
        clock.moveTo(NOW.plus(Duration.ofMinutes(2)));

        assertThat(hold.price()).isEqualTo(list.discountedBy(10)).isNotEqualTo(list);
        assertThat(service.quote(event.id(), hold.id(), AYSE.userId()).price()).isEqualTo(hold.price());
        assertThat(service.confirm(event.id(), hold.id(), AYSE.userId(), "saga").price())
                .isEqualTo(hold.price());
        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isZero();
    }

    @Test
    void theDatabaseFallbackKeepsThePriceToo() {
        join(GOLD, Duration.ofDays(1));
        store.down();

        SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);

        assertThat(service.quote(event.id(), hold.id(), AYSE.userId()).price()).isEqualTo(hold.price());
    }

    @Test
    void releasingGivesTheQuotaBackEvenWhenAnAdministratorReleases() {
        SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isOne();

        service.release(event.id(), hold.id(), ADA);

        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isZero();
    }

    @Test
    void aTakenSlotDoesNotUseTheQuota() {
        service.hold(event.id(), List.of(slot(0)), ZEYNEP);

        assertThatThrownBy(() -> service.hold(event.id(), List.of(slot(0)), AYSE))
                .isInstanceOf(BusinessException.class);

        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isZero();
    }

    @Test
    void aMemberHoldsBeforeTheGeneralSale() {
        event = create(ORHAN);
        eventService.publish(event.id(), ANY, ORHAN);
        Event presale = events.findById(event.id()).orElseThrow().openingSaleAt(NOW.plus(Duration.ofDays(2)));
        events.update(presale);

        assertThatThrownBy(() -> service.hold(event.id(), List.of(slot(0)), AYSE))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("INV-BUS-0024"));
        join(GOLD, Duration.ofDays(30));
        assertThat(service.hold(event.id(), List.of(slot(0)), AYSE).holderId()).isEqualTo(AYSE.userId());
    }

    @Test
    void theSlotsAreHeldForTheHolderUntilTheTimeIsUp() {
        SlotHold hold = service.hold(event.id(), List.of(slot(0), slot(1)), AYSE);

        assertThat(hold.holderId()).isEqualTo(AYSE.userId());
        assertThat(hold.slots()).containsExactly(slot(0), slot(1));
        assertThat(hold.expiresAt()).isEqualTo(NOW.plus(TTL));
        assertThat(statuses())
                .containsExactly(
                        SlotStatus.HELD,
                        SlotStatus.HELD,
                        SlotStatus.AVAILABLE,
                        SlotStatus.AVAILABLE,
                        SlotStatus.AVAILABLE);
    }

    /** Hepsi ya da hiçbiri: biri alınmışsa öbürü de tutulmaz, boş kalır. */
    @Test
    void oneTakenSlotFailsTheWholeHold() {
        service.hold(event.id(), List.of(slot(0)), AYSE);

        assertRejected(
                () -> service.hold(event.id(), List.of(slot(1), slot(0)), ZEYNEP), Reason.CONFLICT, "INV-BUS-0011");
        assertThat(statuses().get(1)).isEqualTo(SlotStatus.AVAILABLE);
        assertThat(service.hold(event.id(), List.of(slot(1)), ZEYNEP).slots()).containsExactly(slot(1));
    }

    @Test
    void aSoldSlotCannotBeHeld() {
        eventSlots.sell(event.id(), slot(2));

        assertRejected(() -> service.hold(event.id(), List.of(slot(2)), AYSE), Reason.CONFLICT, "INV-BUS-0011");
    }

    /**
     * Satış kalıcıdır: Redis'te hâlâ bir tutma görünse de satılmış slot SOLD listelenir. Bölümün hiç boş slotu
     * yoksa da liste tam döner.
     */
    @Test
    void aSoldSlotIsListedAsSoldWhateverTheStoreSays() {
        List<SlotId> all = slotsOfA().stream().map(EventSlot::id).toList();
        service.hold(event.id(), List.of(all.get(0)), AYSE);
        all.forEach(slot -> eventSlots.sell(event.id(), slot));

        assertThat(statuses()).hasSize(5).containsOnly(SlotStatus.SOLD);
    }

    @Test
    void aSlotOfAnotherEventIsRejected() {
        Event other = create(ZEYNEP);
        eventService.publish(other.id(), ANY, ZEYNEP);

        assertThatThrownBy(() -> service.hold(other.id(), List.of(slot(0)), AYSE))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        rejected -> assertThat(rejected.code()).isEqualTo("INV-VAL-0023"));
    }

    @Test
    void slotsAreHeldOnlyForAPublishedEventThatHasNotStarted() {
        Event draft = create(ORHAN);
        assertRejected(() -> service.hold(draft.id(), List.of(slot(0)), ORHAN), Reason.CONFLICT, "INV-BUS-0009");
        assertRejected(() -> service.hold(draft.id(), List.of(slot(0)), AYSE), Reason.NOT_FOUND, "INV-BUS-0001");

        clock.moveTo(event.startsAt());
        assertRejected(() -> service.hold(event.id(), List.of(slot(0)), AYSE), Reason.CONFLICT, "INV-BUS-0010");

        eventService.cancel(event.id(), ANY, ORHAN);
        assertRejected(() -> service.hold(event.id(), List.of(slot(0)), AYSE), Reason.CONFLICT, "INV-BUS-0009");
    }

    @Test
    void whenTheTimeIsUpTheSlotIsFreeAgain() {
        service.hold(event.id(), List.of(slot(0)), AYSE);

        clock.moveTo(NOW.plus(TTL));

        assertThat(statuses().getFirst()).isEqualTo(SlotStatus.AVAILABLE);
        assertThat(service.hold(event.id(), List.of(slot(0)), ZEYNEP).holderId())
                .isEqualTo(ZEYNEP.userId());
    }

    @Nested
    class Release {

        @Test
        void theHolderReleasesAndTheSlotsAreFreeAtOnce() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0), slot(1)), AYSE);

            service.release(event.id(), hold.id(), AYSE);

            assertThat(statuses()).containsOnly(SlotStatus.AVAILABLE);
            assertThat(service.hold(event.id(), List.of(slot(0)), ZEYNEP)).isNotNull();
        }

        /** Başkasının tutması yokmuş gibi: var olduğu sızmaz. */
        @Test
        void someoneElsesHoldIsNotFound() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);

            assertRejected(() -> service.release(event.id(), hold.id(), ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0012");
            assertThat(statuses().getFirst()).isEqualTo(SlotStatus.HELD);
        }

        @Test
        void anAdministratorReleasesAnyHold() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);

            service.release(event.id(), hold.id(), ADA);

            assertThat(statuses().getFirst()).isEqualTo(SlotStatus.AVAILABLE);
        }

        @Test
        void anUnknownOrExpiredHoldIsNotFound() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            HoldId unknown = HoldId.newId(NOW.toEpochMilli());

            assertRejected(() -> service.release(event.id(), unknown, AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
            clock.moveTo(hold.expiresAt());
            assertRejected(() -> service.release(event.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
        }

        @Test
        void aHoldOfAnotherEventIsNotFound() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            Event other = create(ORHAN);
            eventService.publish(other.id(), ANY, ORHAN);

            assertRejected(() -> service.release(other.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
        }
    }

    /** Satış onayı (ADR-0042): booking-service ödemeden sonra çağırır. */
    @Nested
    class Confirm {

        static final String BOOKING = "booking-service";

        @Test
        void theHeldSlotsAreSoldAtTheirSectionPrices() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0), slot(1)), AYSE);

            SlotSale sale = service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING);

            assertThat(sale.holdId()).isEqualTo(hold.id());
            assertThat(sale.slots()).containsExactly(slot(0), slot(1));
            assertThat(sale.price()).isEqualTo(Money.of(new BigDecimal("200"), "TRY"));
            assertThat(sale.soldBy()).isEqualTo(BOOKING);
            assertThat(statuses())
                    .containsExactly(
                            SlotStatus.SOLD,
                            SlotStatus.SOLD,
                            SlotStatus.AVAILABLE,
                            SlotStatus.AVAILABLE,
                            SlotStatus.AVAILABLE);
        }

        /** Satış tutmayı kapatır: Redis'teki tutma bırakılır, satılan tutma bırakılamaz, slot yeniden tutulamaz. */
        @Test
        void aSoldHoldIsNoLongerAHold() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING);

            assertThat(store.find(event.id(), hold.id())).isInstanceOf(SlotHoldStore.Missing.class);
            assertRejected(() -> service.release(event.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
            assertRejected(() -> service.hold(event.id(), List.of(slot(0)), ZEYNEP), Reason.CONFLICT, "INV-BUS-0011");
        }

        /** Ağ tekrarı ya da booking'in yeniden denemesi: hata değil, aynı satış. Süre dolduktan sonra da. */
        @Test
        void aRepeatedConfirmationReturnsTheSameSale() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            SlotSale first = service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING);
            clock.moveTo(NOW.plus(TTL).plus(TTL));

            assertThat(service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING))
                    .isEqualTo(first);
        }

        /** Başkasının tutması ya da satışı "yok": varlığı sızmaz. */
        @Test
        void onlyTheHoldersHoldIsSold() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);

            assertRejected(
                    () -> service.confirm(event.id(), hold.id(), ZEYNEP.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
            assertThat(statuses().getFirst()).isEqualTo(SlotStatus.HELD);

            service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING);
            assertRejected(
                    () -> service.confirm(event.id(), hold.id(), ZEYNEP.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
        }

        @Test
        void aSaleIsFoundOnlyUnderItsOwnEvent() {
            Event other = create(ZEYNEP);
            eventService.publish(other.id(), ANY, ZEYNEP);
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);

            assertRejected(
                    () -> service.confirm(other.id(), hold.id(), AYSE.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
            service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING);
            assertRejected(
                    () -> service.confirm(other.id(), hold.id(), AYSE.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
        }

        @Test
        void anExpiredHoldIsNotSold() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            clock.moveTo(NOW.plus(TTL));

            assertRejected(
                    () -> service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
            assertThat(statuses().getFirst()).isEqualTo(SlotStatus.AVAILABLE);
        }

        @Test
        void anUnknownEventIsNotFound() {
            assertRejected(
                    () -> service.confirm(
                            new EventId(UUID.randomUUID()), HoldId.newId(NOW.toEpochMilli()), AYSE.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0001");
        }

        @Test
        void theHoldOfACancelledEventIsNotSold() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            eventService.cancel(event.id(), ANY, ORHAN);

            assertRejected(
                    () -> service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING),
                    Reason.CONFLICT,
                    "INV-BUS-0019");
        }

        /**
         * Redis ile tablo birbirini görmediği anda (ağ bölünmesi) aynı slot iki yerde tutulmuş olabilir; ilk satış
         * kazanır. Hepsi ya da hiçbiri: öbür slot da satılmaz.
         */
        @Test
        void aSlotSoldMeanwhileFailsTheWholeSale() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0), slot(1)), AYSE);
            eventSlots.sell(event.id(), slot(1));

            assertRejected(
                    () -> service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING),
                    Reason.CONFLICT,
                    "INV-BUS-0011");
            assertThat(statuses().getFirst()).isEqualTo(SlotStatus.HELD);
            assertThat(eventSlots.findSale(hold.id())).isEmpty();
        }

        @Test
        void aDatabaseHoldIsSoldWhileTheStoreIsDown() {
            store.down();
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);

            service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING);

            assertThat(eventSlots.findHeldInDatabase(event.id(), hold.id(), NOW))
                    .isEmpty();
            assertThat(statuses().getFirst()).isEqualTo(SlotStatus.SOLD);
        }

        /** Tutma Redis'te olabilir; olup olmadığı bilinmiyor. "Yok" da "satıldı" da denmez. */
        @Test
        void aHoldInTheUnreachableStoreIsNotSold() {
            SlotHold inRedis = service.hold(event.id(), List.of(slot(0)), AYSE);
            store.down();

            assertThatThrownBy(() -> service.confirm(event.id(), inRedis.id(), AYSE.userId(), BOOKING))
                    .isInstanceOfSatisfying(
                            SystemException.class,
                            failed -> assertThat(failed.code()).isEqualTo("INV-SYS-0001"));
        }
        /** Satılan tutma artık tutma değil: Redis'e ulaşılamasa da bırakma 404, tekrarlanan onay aynı satış. */
        @Test
        void aSoldHoldIsKnownWhileTheStoreIsDown() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            SlotSale sale = service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING);
            store.down();

            assertRejected(() -> service.release(event.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
            assertThat(service.confirm(event.id(), hold.id(), AYSE.userId(), BOOKING))
                    .isEqualTo(sale);
        }
    }

    /** Teklif (ADR-0046): booking-service rezervasyonu açarken; onaydaki denetimler, yazmadan. */
    @Nested
    class Quote {

        @Test
        void theHoldIsQuotedAtItsSectionPricesWithoutSellingIt() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0), slot(1)), AYSE);

            HoldQuote quote = service.quote(event.id(), hold.id(), AYSE.userId());

            assertThat(quote)
                    .isEqualTo(new HoldQuote(
                            hold.id(),
                            AYSE.userId(),
                            ORHAN.asProvider(),
                            Money.of(new BigDecimal("200"), "TRY"),
                            hold.expiresAt(),
                            HeldItems.of(hold, slotsOfA())));
            assertThat(quote.items())
                    .isEqualTo(new HeldItems.Slots(slotsOfA().subList(0, 2).stream()
                            .map(slot -> new HeldItems.SlotPosition(slot.section(), slot.row(), slot.number()))
                            .toList()));
            assertThat(statuses().subList(0, 2)).containsExactly(SlotStatus.HELD, SlotStatus.HELD);
            assertThat(eventSlots.findSale(hold.id())).isEmpty();
        }

        @Test
        void someoneElsesExpiredOrSoldHoldIsNotFound() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            SlotHold expiring = service.hold(event.id(), List.of(slot(1)), AYSE);

            assertRejected(
                    () -> service.quote(event.id(), hold.id(), ZEYNEP.userId()), Reason.NOT_FOUND, "INV-BUS-0012");
            service.confirm(event.id(), hold.id(), AYSE.userId(), Confirm.BOOKING);
            assertRejected(() -> service.quote(event.id(), hold.id(), AYSE.userId()), Reason.NOT_FOUND, "INV-BUS-0012");
            clock.moveTo(NOW.plus(TTL));
            assertRejected(
                    () -> service.quote(event.id(), expiring.id(), AYSE.userId()), Reason.NOT_FOUND, "INV-BUS-0012");
        }

        @Test
        void anUnknownOrCancelledEventIsRejected() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);

            assertRejected(
                    () -> service.quote(new EventId(UUID.randomUUID()), hold.id(), AYSE.userId()),
                    Reason.NOT_FOUND,
                    "INV-BUS-0001");
            eventService.cancel(event.id(), ANY, ORHAN);
            assertRejected(() -> service.quote(event.id(), hold.id(), AYSE.userId()), Reason.CONFLICT, "INV-BUS-0019");
        }

        @Test
        void aDatabaseHoldIsQuotedWhileTheStoreIsDownButARedisHoldIsUnknown() {
            SlotHold inRedis = service.hold(event.id(), List.of(slot(0)), AYSE);
            store.down();
            SlotHold inDatabase = service.hold(event.id(), List.of(slot(1)), AYSE);

            assertThat(service.quote(event.id(), inDatabase.id(), AYSE.userId()).holdId())
                    .isEqualTo(inDatabase.id());
            assertThatThrownBy(() -> service.quote(event.id(), inRedis.id(), AYSE.userId()))
                    .isInstanceOfSatisfying(
                            SystemException.class,
                            failed -> assertThat(failed.code()).isEqualTo("INV-SYS-0001"));
        }
    }

    /** Redis'e ulaşılamıyor: tutma tabloya yazılır (ADR-0032). */
    @Nested
    class WhenTheStoreIsDown {

        @BeforeEach
        void storeDown() {
            store.down();
        }

        @Test
        void theHoldIsWrittenToTheDatabaseWithTheSameRules() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0), slot(1)), AYSE);

            assertThat(eventSlots.findHeldInDatabase(event.id(), hold.id(), NOW))
                    .contains(hold);
            assertThat(statuses().subList(0, 3))
                    .containsExactly(SlotStatus.HELD, SlotStatus.HELD, SlotStatus.AVAILABLE);
            assertRejected(
                    () -> service.hold(event.id(), List.of(slot(2), slot(1)), ZEYNEP), Reason.CONFLICT, "INV-BUS-0011");
            assertThat(statuses().get(2)).isEqualTo(SlotStatus.AVAILABLE);
        }

        /** Redis geri gelince de tablodaki tutma geçerli: tutmadan önce tablo okunur. */
        @Test
        void aDatabaseHoldStillCountsWhenTheStoreIsBack() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);
            store.up();

            assertRejected(() -> service.hold(event.id(), List.of(slot(0)), ZEYNEP), Reason.CONFLICT, "INV-BUS-0011");
            service.release(event.id(), hold.id(), AYSE);
            assertThat(service.hold(event.id(), List.of(slot(0)), ZEYNEP)).isNotNull();
        }

        @Test
        void aDatabaseHoldExpiresToo() {
            service.hold(event.id(), List.of(slot(0)), AYSE);

            clock.moveTo(NOW.plus(TTL));

            assertThat(statuses().getFirst()).isEqualTo(SlotStatus.AVAILABLE);
            assertThat(service.hold(event.id(), List.of(slot(0)), ZEYNEP)).isNotNull();
        }

        @Test
        void theHolderReleasesADatabaseHold() {
            SlotHold hold = service.hold(event.id(), List.of(slot(0)), AYSE);

            assertRejected(() -> service.release(event.id(), hold.id(), ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0012");
            service.release(event.id(), hold.id(), AYSE);

            assertThat(statuses().getFirst()).isEqualTo(SlotStatus.AVAILABLE);
        }

        /** Tutma Redis'te olabilir; olup olmadığı bilinmiyor. "Bırakıldı" denmez. */
        @Test
        void aHoldThatIsNotInTheDatabaseCannotBeReleased() {
            store.up();
            SlotHold inRedis = service.hold(event.id(), List.of(slot(0)), AYSE);
            store.down();

            assertThatThrownBy(() -> service.release(event.id(), inRedis.id(), AYSE))
                    .isInstanceOfSatisfying(
                            SystemException.class,
                            failed -> assertThat(failed.code()).isEqualTo("INV-SYS-0001"));
        }

        /** Liste Redis'e bağlı değil; Redis'teki tutmalar o sırada görünmez. */
        @Test
        void theSlotsAreListedWithoutTheStoresHolds() {
            store.up();
            service.hold(event.id(), List.of(slot(0)), AYSE);
            store.down();

            assertThat(statuses()).containsOnly(SlotStatus.AVAILABLE);
        }
    }

    /** İleri alınabilen saat: süre dolumunu beklemeden sınamak için. */
    static final class MovableClock extends Clock {

        private volatile Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        void moveTo(Instant instant) {
            now = instant;
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
    /** İş sayacı (ADR-0061): tür slot; açılan, bırakılan, satılan. Tekrarlanan onay sayılmaz. */
    @Test
    void holdsAreCountedByOutcome() {
        SlotHold released = service.hold(event.id(), List.of(slot(0)), AYSE);
        service.release(event.id(), released.id(), AYSE);
        SlotHold sold = service.hold(event.id(), List.of(slot(1)), AYSE);
        service.confirm(event.id(), sold.id(), AYSE.userId(), "booking-service");
        service.confirm(event.id(), sold.id(), AYSE.userId(), "booking-service");

        assertThat(counted("slot", "created")).isEqualTo(2);
        assertThat(counted("slot", "released")).isEqualTo(1);
        assertThat(counted("slot", "confirmed")).isEqualTo(1);
    }

    long counted(String kind, String outcome) {
        Attributes expected = Attributes.of(HoldMetrics.KIND, kind, HoldMetrics.OUTCOME, outcome);
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(HoldMetrics.INSTRUMENT))
                .flatMap(metric -> metric.getLongSumData().getPoints().stream())
                .filter(point -> point.getAttributes().equals(expected))
                .mapToLong(point -> point.getValue())
                .sum();
    }
}
