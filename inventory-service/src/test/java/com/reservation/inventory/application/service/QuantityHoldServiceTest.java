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
import com.reservation.inventory.application.port.in.QuantityHoldCommands.Availability;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.inventory.application.service.SlotHoldServiceTest.MovableClock;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HeldItems;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Pool;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.QuantitySale;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.error.ValidationException;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Adet tutma use case'i (ADR-0040): gerçek servis, bellek içi depolar, ileri alınabilen saat. Redis'in yerinde
 * {@link InMemoryQuantityHoldStore}; {@code down()} Redis'e ulaşılamıyormuş gibi yapar. Lua betiği ve satır kilidi:
 * {@code RedisQuantityHoldStoreIT}, {@code QuantityHoldApiIT}, {@code QuantityHoldFallbackIT}.
 */
class QuantityHoldServiceTest {

    static final Duration TTL = Duration.ofMinutes(10);
    static final SectionCode SAHA = new SectionCode("SAHA");
    static final SectionCode A = new SectionCode("A");
    static final Requester JOHN = Requester.user(UUID.fromString("55555555-5555-4555-8555-555555555555"));
    static final Requester ADA = Requester.administrator(UUID.fromString("33333333-3333-4333-8333-333333333333"));

    final MovableClock clock = new MovableClock(NOW);
    final InMemoryResourceRepository resources = new InMemoryResourceRepository();
    final InMemoryEventRepository events = new InMemoryEventRepository();
    final InMemoryResourceOccupancy occupancy = new InMemoryResourceOccupancy(events);
    final InMemoryEventSlotRepository eventSlots = new InMemoryEventSlotRepository(resources);
    final InMemoryEventPoolRepository pools = new InMemoryEventPoolRepository(resources);
    final InMemoryQuantityHoldStore store = new InMemoryQuantityHoldStore(clock);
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
            pools,
            occupancy,
            new InMemorySlotHoldStore(clock),
            event -> {},
            new RecordingCatalogEvents(),
            clock);
    final InMemoryMembershipRepository memberships = new InMemoryMembershipRepository();
    final InMemoryHoldQuota quota = new InMemoryHoldQuota(clock);
    final HoldProperties holds = new HoldProperties(TTL, Duration.ofMinutes(5), 20);
    final MemberHolds members = new MemberHolds(memberships, quota, holds);
    final QuantityHoldService service = new QuantityHoldService(events, pools, store, clock, holds, metrics, members);

    Event event;

    /** Bölüm A numaralı (1 sıra, 3 slot); SAHA ayakta, 5 kişilik. Etkinlik 10 gün sonra. */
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
                                List.of(new Section(A, List.of(new SlotRow("1", 3))), Section.standing(SAHA, 5)),
                                Duration.ZERO,
                                null),
                        provider);
        return eventService.create(
                new CreateEventCommand(
                        "Konser",
                        resource.id(),
                        NOW.plus(Duration.ofDays(10)),
                        NOW.plus(Duration.ofDays(10)).plus(Duration.ofHours(2)),
                        List.of(price("A"), price("SAHA"))),
                provider);
    }

    int available() {
        return service.availability(event.id(), SAHA, AYSE).available();
    }

    static void assertFull(Runnable call, int requested, int available) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class, rejected -> {
            assertThat(rejected.reason()).isEqualTo(Reason.CONFLICT);
            assertThat(rejected.code()).isEqualTo("INV-BUS-0017");
            assertThat(rejected.args()).containsExactly(requested, available);
        });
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
        Money list = event.priceOf(SAHA).times(2);
        join(GOLD, Duration.ofMinutes(1));

        QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);
        clock.moveTo(NOW.plus(Duration.ofMinutes(2)));

        assertThat(hold.price()).isEqualTo(list.discountedBy(10)).isNotEqualTo(list);
        assertThat(service.quote(event.id(), SAHA, hold.id(), AYSE.userId()).price())
                .isEqualTo(hold.price());
        assertThat(service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), "saga")
                        .price())
                .isEqualTo(hold.price());
        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isZero();
    }

    @Test
    void releasingAndAFullSectionGiveTheQuotaBack() {
        QuantityHold hold = service.hold(event.id(), SAHA, 5, AYSE);
        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isOne();
        assertThatThrownBy(() -> service.hold(event.id(), SAHA, 1, ZEYNEP)).isInstanceOf(BusinessException.class);
        assertThat(quota.openHolds(ZEYNEP.userId(), ORHAN.asProvider())).isZero();

        service.release(event.id(), SAHA, hold.id(), AYSE);

        assertThat(quota.openHolds(AYSE.userId(), ORHAN.asProvider())).isZero();
    }

    @Test
    void aMemberHoldsBeforeTheGeneralSale() {
        event = create(ORHAN);
        eventService.publish(event.id(), ANY, ORHAN);
        Event presale = events.findById(event.id()).orElseThrow().openingSaleAt(NOW.plus(Duration.ofDays(2)));
        events.update(presale);

        assertThatThrownBy(() -> service.hold(event.id(), SAHA, 1, AYSE))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("INV-BUS-0024"));
        join(GOLD, Duration.ofDays(30));
        assertThat(service.hold(event.id(), SAHA, 1, AYSE).holderId()).isEqualTo(AYSE.userId());
    }

    @Test
    void placesAreHeldForTheHolderUntilTheTimeIsUp() {
        assertThat(service.availability(event.id(), SAHA, AYSE)).isEqualTo(new Availability(SAHA, 5, 5));

        QuantityHold hold = service.hold(event.id(), SAHA, 3, AYSE);

        assertThat(hold.holderId()).isEqualTo(AYSE.userId());
        assertThat(hold.section()).isEqualTo(SAHA);
        assertThat(hold.quantity()).isEqualTo(3);
        assertThat(hold.expiresAt()).isEqualTo(NOW.plus(TTL));
        assertThat(available()).isEqualTo(2);
        assertThat(store.storedHolds()).isOne();
        assertThat(pools.storedHolds()).isZero();

        clock.moveTo(hold.expiresAt());
        assertThat(available()).isEqualTo(5);
        assertThat(service.hold(event.id(), SAHA, 5, JOHN).quantity()).isEqualTo(5);
    }

    /** Kalan tam sığar; bir fazlası hiç tutulmaz, kaç yerin boş olduğu söylenir. */
    @Test
    void allOrNothing() {
        service.hold(event.id(), SAHA, 3, AYSE);

        assertFull(() -> service.hold(event.id(), SAHA, 3, JOHN), 3, 2);
        assertThat(available()).isEqualTo(2);

        service.hold(event.id(), SAHA, 2, JOHN);
        assertThat(available()).isZero();
        assertFull(() -> service.hold(event.id(), SAHA, 1, ZEYNEP), 1, 0);
    }

    @Test
    void theQuantityIsBetweenOneAndTen() {
        for (int quantity : new int[] {0, 11}) {
            assertThatThrownBy(() -> service.hold(event.id(), SAHA, quantity, AYSE))
                    .isInstanceOfSatisfying(
                            ValidationException.class,
                            rejected -> assertThat(rejected.code()).isEqualTo("INV-VAL-0032"));
        }
    }

    @Test
    void aNumberedSectionHasNoPool() {
        assertRejected(() -> service.hold(event.id(), A, 1, AYSE), Reason.CONFLICT, "INV-BUS-0016");
        assertRejected(() -> service.availability(event.id(), A, AYSE), Reason.CONFLICT, "INV-BUS-0016");
        assertThatThrownBy(() -> service.hold(event.id(), new SectionCode("YOK"), 1, AYSE))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        rejected -> assertThat(rejected.code()).isEqualTo("INV-VAL-0013"));
    }

    @Test
    void aStandingSectionHasNoSlots() {
        assertRejected(() -> eventService.slots(event.id(), SAHA, AYSE), Reason.CONFLICT, "INV-BUS-0018");
        assertThat(eventService.slots(event.id(), A, AYSE).slots()).hasSize(3);
    }

    @Test
    void onlyAPublishedEventBeforeItStartsCanBeHeld() {
        Event draft = create(ORHAN);
        assertRejected(() -> service.hold(draft.id(), SAHA, 1, ORHAN), Reason.CONFLICT, "INV-BUS-0009");
        assertRejected(() -> service.availability(draft.id(), SAHA, ORHAN), Reason.CONFLICT, "INV-BUS-0008");
        // Başkasının taslağı görünmez.
        assertRejected(() -> service.availability(draft.id(), SAHA, AYSE), Reason.NOT_FOUND, "INV-BUS-0001");

        clock.moveTo(event.startsAt());
        assertRejected(() -> service.hold(event.id(), SAHA, 1, AYSE), Reason.CONFLICT, "INV-BUS-0010");
    }

    @Nested
    class Release {

        @Test
        void theHolderReleasesAndThePlacesReturn() {
            QuantityHold hold = service.hold(event.id(), SAHA, 4, AYSE);

            // Başkasının tutması yokmuş gibi.
            assertRejected(() -> service.release(event.id(), SAHA, hold.id(), JOHN), Reason.NOT_FOUND, "INV-BUS-0012");
            assertThat(available()).isOne();

            service.release(event.id(), SAHA, hold.id(), AYSE);
            assertThat(available()).isEqualTo(5);
            assertRejected(() -> service.release(event.id(), SAHA, hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
        }

        @Test
        void anAdministratorReleasesAnyHold() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);

            service.release(event.id(), SAHA, hold.id(), ADA);

            assertThat(available()).isEqualTo(5);
        }

        @Test
        void anUnknownHoldIsNotFound() {
            assertRejected(
                    () -> service.release(event.id(), SAHA, new HoldId(UUID.randomUUID()), AYSE),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
        }
    }

    /** Satış onayı (ADR-0042). */
    @Nested
    class Confirm {

        static final String BOOKING = "booking-service";

        @Test
        void theHeldPlacesAreSoldAtTheSectionPrice() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);

            QuantitySale sale = service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING);

            assertThat(sale.quantity()).isEqualTo(2);
            assertThat(sale.price()).isEqualTo(Money.of(new BigDecimal("200"), "TRY"));
            assertThat(sale.soldBy()).isEqualTo(BOOKING);
            assertThat(store.find(event.id(), SAHA, hold.id())).isInstanceOf(QuantityHoldStore.Missing.class);
            assertThat(available()).isEqualTo(3);
            assertRejected(() -> service.release(event.id(), SAHA, hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
        }

        /** Satılan yer, tutmanın süresi dolunca havuza dönmez. */
        @Test
        void soldPlacesStaySoldAfterTheHoldWouldHaveExpired() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);
            service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING);

            clock.moveTo(NOW.plus(TTL));

            assertThat(available()).isEqualTo(3);
            assertFull(() -> service.hold(event.id(), SAHA, 4, ZEYNEP), 4, 3);
        }

        @Test
        void aRepeatedConfirmationReturnsTheSameSale() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);
            QuantitySale first = service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING);

            assertThat(service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING))
                    .isEqualTo(first);
            assertThat(available()).isEqualTo(3);
        }

        @Test
        void onlyTheHoldersHoldIsSold() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);

            assertRejected(
                    () -> service.confirm(event.id(), SAHA, hold.id(), ZEYNEP.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
            // 404 yetmez: başkasının onayı satışı yazıp sonra "yok" dese de aynı hata döner.
            assertThat(pools.findSale(hold.id())).isEmpty();
            service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING);
            assertRejected(
                    () -> service.confirm(event.id(), SAHA, hold.id(), ZEYNEP.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
            assertRejected(
                    () -> service.confirm(event.id(), A, hold.id(), AYSE.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
        }

        @Test
        void anExpiredHoldIsNotSold() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);
            clock.moveTo(NOW.plus(TTL));

            assertRejected(
                    () -> service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
            assertThat(available()).isEqualTo(5);
        }

        @Test
        void anUnknownEventIsNotFound() {
            assertRejected(
                    () -> service.confirm(
                            new EventId(UUID.randomUUID()),
                            SAHA,
                            HoldId.newId(NOW.toEpochMilli()),
                            AYSE.userId(),
                            BOOKING),
                    Reason.NOT_FOUND,
                    "INV-BUS-0001");
        }

        @Test
        void theHoldOfACancelledEventIsNotSold() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);
            eventService.cancel(event.id(), ANY, ORHAN);

            assertRejected(
                    () -> service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING),
                    Reason.CONFLICT,
                    "INV-BUS-0019");
        }

        /**
         * Redis ile tablo birbirini görmediği anda iki yere tutulmuş yerler kapasiteyi aşamaz: Redis'te 3 tutuldu, bu
         * arada 3 yer başka yoldan satıldı (5 kişilik bölüm). Satış reddedilir, hiçbir şey yazılmaz.
         */
        @Test
        void placesSoldMeanwhileFailTheSale() {
            QuantityHold hold = service.hold(event.id(), SAHA, 3, AYSE);
            pools.sellOutside(event.id(), SAHA, 3);

            assertThatThrownBy(() -> service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING))
                    .isInstanceOfSatisfying(BusinessException.class, rejected -> {
                        assertThat(rejected.reason()).isEqualTo(Reason.CONFLICT);
                        assertThat(rejected.code()).isEqualTo("INV-BUS-0020");
                        assertThat(rejected.args()).containsExactly(3, SAHA);
                    });
            assertThat(pools.findSale(hold.id())).isEmpty();
            assertThat(pools.find(event.id(), SAHA, NOW).orElseThrow().sold()).isEqualTo(3);
        }

        @Test
        void aDatabaseHoldIsSoldWhileTheStoreIsDown() {
            store.down();
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);

            service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING);

            assertThat(pools.storedHolds()).isZero();
            store.up();
            assertThat(available()).isEqualTo(3);
        }

        @Test
        void aHoldInTheUnreachableStoreIsNotSold() {
            QuantityHold inRedis = service.hold(event.id(), SAHA, 2, AYSE);
            store.down();

            assertThatThrownBy(() -> service.confirm(event.id(), SAHA, inRedis.id(), AYSE.userId(), BOOKING))
                    .isInstanceOfSatisfying(
                            SystemException.class,
                            failed -> assertThat(failed.code()).isEqualTo("INV-SYS-0001"));
        }
        /** Satılan tutma artık tutma değil: Redis'e ulaşılamasa da bırakma 404, tekrarlanan onay aynı satış. */
        @Test
        void aSoldHoldIsKnownWhileTheStoreIsDown() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);
            QuantitySale sale = service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING);
            store.down();

            assertRejected(() -> service.release(event.id(), SAHA, hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
            assertThat(service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), BOOKING))
                    .isEqualTo(sale);
        }
    }

    /** Teklif (ADR-0046): onaydaki denetimler, yazmadan. */
    @Nested
    class Quote {

        @Test
        void theHoldIsQuotedAtTheSectionPriceWithoutSellingIt() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);

            assertThat(service.quote(event.id(), SAHA, hold.id(), AYSE.userId()))
                    .isEqualTo(new HoldQuote(
                            hold.id(),
                            AYSE.userId(),
                            ORHAN.asProvider(),
                            Money.of(new BigDecimal("200"), "TRY"),
                            hold.expiresAt(),
                            new HeldItems.Quantity(2)));
            assertThat(available()).isEqualTo(3);
            assertThat(pools.findSale(hold.id())).isEmpty();
        }

        @Test
        void someoneElsesExpiredOrSoldHoldIsNotFound() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);
            QuantityHold expiring = service.hold(event.id(), SAHA, 1, AYSE);

            assertRejected(
                    () -> service.quote(event.id(), SAHA, hold.id(), ZEYNEP.userId()),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
            service.confirm(event.id(), SAHA, hold.id(), AYSE.userId(), Confirm.BOOKING);
            assertRejected(
                    () -> service.quote(event.id(), SAHA, hold.id(), AYSE.userId()), Reason.NOT_FOUND, "INV-BUS-0012");
            clock.moveTo(NOW.plus(TTL));
            assertRejected(
                    () -> service.quote(event.id(), SAHA, expiring.id(), AYSE.userId()),
                    Reason.NOT_FOUND,
                    "INV-BUS-0012");
        }

        @Test
        void anUnknownOrCancelledEventIsRejected() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);

            assertRejected(
                    () -> service.quote(new EventId(UUID.randomUUID()), SAHA, hold.id(), AYSE.userId()),
                    Reason.NOT_FOUND,
                    "INV-BUS-0001");
            eventService.cancel(event.id(), ANY, ORHAN);
            assertRejected(
                    () -> service.quote(event.id(), SAHA, hold.id(), AYSE.userId()), Reason.CONFLICT, "INV-BUS-0019");
        }

        @Test
        void aHoldInTheUnreachableStoreIsUnknown() {
            QuantityHold inRedis = service.hold(event.id(), SAHA, 2, AYSE);
            store.down();
            QuantityHold inDatabase = service.hold(event.id(), SAHA, 1, AYSE);

            assertThat(service.quote(event.id(), SAHA, inDatabase.id(), AYSE.userId())
                            .holdId())
                    .isEqualTo(inDatabase.id());
            assertThatThrownBy(() -> service.quote(event.id(), SAHA, inRedis.id(), AYSE.userId()))
                    .isInstanceOfSatisfying(
                            SystemException.class,
                            failed -> assertThat(failed.code()).isEqualTo("INV-SYS-0001"));
        }
    }

    /** Redis'e ulaşılamazken: aynı kural tabloda. */
    @Nested
    class StoreDown {

        @BeforeEach
        void down() {
            store.down();
        }

        @Test
        void theHoldIsWrittenToTheDatabaseWithTheSameRule() {
            QuantityHold hold = service.hold(event.id(), SAHA, 3, AYSE);

            assertThat(pools.storedHolds()).isOne();
            assertThat(store.storedHolds()).isZero();
            assertThat(available()).isEqualTo(2);
            assertFull(() -> service.hold(event.id(), SAHA, 3, JOHN), 3, 2);

            service.release(event.id(), SAHA, hold.id(), AYSE);
            assertThat(available()).isEqualTo(5);
        }

        @Test
        void theLastPlacesFitExactly() {
            service.hold(event.id(), SAHA, 5, AYSE);

            assertThat(available()).isZero();
        }

        /** Tablodaki tutmayı da yalnızca tutan bırakır; başkası için yok. */
        @Test
        void someoneElseCannotReleaseAHoldInTheDatabase() {
            QuantityHold hold = service.hold(event.id(), SAHA, 2, AYSE);

            assertRejected(() -> service.release(event.id(), SAHA, hold.id(), JOHN), Reason.NOT_FOUND, "INV-BUS-0012");
            assertThat(pools.storedHolds()).isOne();
        }

        @Test
        void theDatabaseRejectsWhenSomeoneTookThePlacesSinceTheCheck() {
            // Denetimden sonra başkası tuttu: depo yazmaz, kalan boş yeri söyler.
            QuantityHold early =
                    new QuantityHold(new HoldId(UUID.randomUUID()), event.id(), SAHA, JOHN.userId(), 4, NOW.plus(TTL));
            InMemoryEventPoolRepository racing = new InMemoryEventPoolRepository(resources) {
                @Override
                public synchronized int holdInDatabase(QuantityHold hold, Instant now) {
                    pools.holdInDatabase(early, now);
                    return pools.holdInDatabase(hold, now);
                }

                @Override
                public Optional<Pool> find(EventId id, SectionCode section, Instant now) {
                    return pools.find(id, section, now);
                }
            };
            QuantityHoldService raced = new QuantityHoldService(events, racing, store, clock, holds, metrics, members);

            assertFull(() -> raced.hold(event.id(), SAHA, 2, AYSE), 2, 1);
            assertThat(pools.storedHolds()).isOne();
        }

        @Test
        void aHoldThatIsNeitherInTheDatabaseNorReachableIsUnknown() {
            assertThatThrownBy(() -> service.release(event.id(), SAHA, new HoldId(UUID.randomUUID()), AYSE))
                    .isInstanceOfSatisfying(
                            SystemException.class,
                            failed -> assertThat(failed.code()).isEqualTo("INV-SYS-0001"));
        }

        @Test
        void availabilityLeavesOutTheStoreHolds() {
            store.up();
            service.hold(event.id(), SAHA, 2, AYSE);
            store.down();

            assertThat(available()).isEqualTo(5);
        }

        /** Redis açılınca tablodaki tutmalar sınırdan düşülür: iki yerdeki tutmalar birlikte kapasiteyi aşmaz. */
        @Test
        void afterTheStoreIsBackTheDatabaseHoldsStillCount() {
            QuantityHold inDatabase = service.hold(event.id(), SAHA, 3, AYSE);
            store.up();

            assertFull(() -> service.hold(event.id(), SAHA, 3, JOHN), 3, 2);
            service.hold(event.id(), SAHA, 2, JOHN);
            assertThat(available()).isZero();

            // Tablodaki tutma Redis açıkken de bırakılır: Redis'te yok, tabloda var.
            service.release(event.id(), SAHA, inDatabase.id(), AYSE);
            assertThat(available()).isEqualTo(3);
        }
    }

    /** Sınırı Redis de uygular: tablo yer gösterse de Redis'teki tutmalar dolduysa 409. */
    @Test
    void theStoreAppliesTheLimitToItsOwnHolds() {
        service.hold(event.id(), SAHA, 4, AYSE);

        assertFull(() -> service.hold(event.id(), SAHA, 2, JOHN), 2, 1);
    }

    @Test
    void theScheduledPurgeRemovesExpiredDatabaseHolds() {
        store.down();
        QuantityHold hold = service.hold(event.id(), SAHA, 1, AYSE);
        ExpiredHoldService purger = new ExpiredHoldService(occupancy, pools, clock, metrics);

        assertThat(purger.purge()).isZero();
        clock.moveTo(hold.expiresAt());
        assertThat(purger.purge()).isOne();
        assertThat(pools.storedHolds()).isZero();
        assertThat(counted("quantity", "expired")).isEqualTo(1);
    }
    /** İş sayacı (ADR-0061): tür quantity; açılan, bırakılan, satılan. */
    @Test
    void holdsAreCountedByOutcome() {
        QuantityHold released = service.hold(event.id(), SAHA, 1, AYSE);
        service.release(event.id(), SAHA, released.id(), AYSE);
        QuantityHold sold = service.hold(event.id(), SAHA, 2, AYSE);
        service.confirm(event.id(), SAHA, sold.id(), AYSE.userId(), "booking-service");

        assertThat(counted("quantity", "created")).isEqualTo(2);
        assertThat(counted("quantity", "released")).isEqualTo(1);
        assertThat(counted("quantity", "confirmed")).isEqualTo(1);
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
