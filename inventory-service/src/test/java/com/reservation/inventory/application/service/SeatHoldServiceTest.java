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
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventSeat;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.SeatStatus;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.error.ValidationException;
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
 * Koltuk tutma use case'i (ADR-0032): gerçek servis, bellek içi depolar, ileri alınabilen saat. Redis'in yerinde
 * {@link InMemorySeatHoldStore}; {@code down()} Redis'e ulaşılamıyormuş gibi yapar.
 */
class SeatHoldServiceTest {

    static final Duration TTL = Duration.ofMinutes(10);
    static final SectionCode A = new SectionCode("A");
    static final Requester ADA = Requester.administrator(UUID.fromString("33333333-3333-4333-8333-333333333333"));

    final MovableClock clock = new MovableClock(NOW);
    final InMemoryResourceRepository resources = new InMemoryResourceRepository();
    final InMemoryEventRepository events = new InMemoryEventRepository();
    final InMemoryResourceOccupancy occupancy = new InMemoryResourceOccupancy(events);
    final InMemoryEventSeatRepository eventSeats = new InMemoryEventSeatRepository(resources);
    final InMemorySeatHoldStore store = new InMemorySeatHoldStore(clock);
    final EventService eventService = new EventService(events, resources, eventSeats, occupancy, store, clock);
    final SeatHoldService service =
            new SeatHoldService(events, eventSeats, store, clock, new HoldProperties(TTL, Duration.ofMinutes(5)));

    Event event;

    /** Bölüm A: sıra 1 (3 koltuk), sıra 2 (2 koltuk). Bölüm B: sıra 1 (4 koltuk). Etkinlik 10 gün sonra. */
    @BeforeEach
    void publishedEvent() {
        event = create(ORHAN);
        eventService.publish(event.id(), ANY, ORHAN);
    }

    Event create(Requester provider) {
        var resource = new ResourceService(resources, occupancy, clock)
                .define(
                        new DefineResourceCommand(
                                "Ankara Arena",
                                List.of(
                                        new Section(A, List.of(new SeatRow("1", 3), new SeatRow("2", 2))),
                                        new Section(new SectionCode("B"), List.of(new SeatRow("1", 4)))),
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

    /** Bölüm A'nın koltukları, sırasıyla. */
    List<EventSeat> seatsOfA() {
        return eventService.seats(event.id(), A, AYSE).seats();
    }

    SeatId seat(int index) {
        return seatsOfA().get(index).id();
    }

    List<SeatStatus> statuses() {
        return seatsOfA().stream().map(EventSeat::status).toList();
    }

    @Test
    void theSeatsAreHeldForTheHolderUntilTheTimeIsUp() {
        SeatHold hold = service.hold(event.id(), List.of(seat(0), seat(1)), AYSE);

        assertThat(hold.holderId()).isEqualTo(AYSE.userId());
        assertThat(hold.seats()).containsExactly(seat(0), seat(1));
        assertThat(hold.expiresAt()).isEqualTo(NOW.plus(TTL));
        assertThat(statuses())
                .containsExactly(
                        SeatStatus.HELD,
                        SeatStatus.HELD,
                        SeatStatus.AVAILABLE,
                        SeatStatus.AVAILABLE,
                        SeatStatus.AVAILABLE);
    }

    /** Hepsi ya da hiçbiri: biri alınmışsa öbürü de tutulmaz, boş kalır. */
    @Test
    void oneTakenSeatFailsTheWholeHold() {
        service.hold(event.id(), List.of(seat(0)), AYSE);

        assertRejected(
                () -> service.hold(event.id(), List.of(seat(1), seat(0)), ZEYNEP), Reason.CONFLICT, "INV-BUS-0011");
        assertThat(statuses().get(1)).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(service.hold(event.id(), List.of(seat(1)), ZEYNEP).seats()).containsExactly(seat(1));
    }

    @Test
    void aSoldSeatCannotBeHeld() {
        eventSeats.sell(event.id(), seat(2));

        assertRejected(() -> service.hold(event.id(), List.of(seat(2)), AYSE), Reason.CONFLICT, "INV-BUS-0011");
    }

    /**
     * Satış kalıcıdır: Redis'te hâlâ bir tutma görünse de satılmış koltuk SOLD listelenir. Bölümün hiç boş koltuğu
     * yoksa da liste tam döner.
     */
    @Test
    void aSoldSeatIsListedAsSoldWhateverTheStoreSays() {
        List<SeatId> all = seatsOfA().stream().map(EventSeat::id).toList();
        service.hold(event.id(), List.of(all.get(0)), AYSE);
        all.forEach(seat -> eventSeats.sell(event.id(), seat));

        assertThat(statuses()).hasSize(5).containsOnly(SeatStatus.SOLD);
    }

    @Test
    void aSeatOfAnotherEventIsRejected() {
        Event other = create(ZEYNEP);
        eventService.publish(other.id(), ANY, ZEYNEP);

        assertThatThrownBy(() -> service.hold(other.id(), List.of(seat(0)), AYSE))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        rejected -> assertThat(rejected.code()).isEqualTo("INV-VAL-0023"));
    }

    @Test
    void seatsAreHeldOnlyForAPublishedEventThatHasNotStarted() {
        Event draft = create(ORHAN);
        assertRejected(() -> service.hold(draft.id(), List.of(seat(0)), ORHAN), Reason.CONFLICT, "INV-BUS-0009");
        assertRejected(() -> service.hold(draft.id(), List.of(seat(0)), AYSE), Reason.NOT_FOUND, "INV-BUS-0001");

        clock.moveTo(event.startsAt());
        assertRejected(() -> service.hold(event.id(), List.of(seat(0)), AYSE), Reason.CONFLICT, "INV-BUS-0010");

        eventService.cancel(event.id(), ANY, ORHAN);
        assertRejected(() -> service.hold(event.id(), List.of(seat(0)), AYSE), Reason.CONFLICT, "INV-BUS-0009");
    }

    @Test
    void whenTheTimeIsUpTheSeatIsFreeAgain() {
        service.hold(event.id(), List.of(seat(0)), AYSE);

        clock.moveTo(NOW.plus(TTL));

        assertThat(statuses().getFirst()).isEqualTo(SeatStatus.AVAILABLE);
        assertThat(service.hold(event.id(), List.of(seat(0)), ZEYNEP).holderId())
                .isEqualTo(ZEYNEP.userId());
    }

    @Nested
    class Release {

        @Test
        void theHolderReleasesAndTheSeatsAreFreeAtOnce() {
            SeatHold hold = service.hold(event.id(), List.of(seat(0), seat(1)), AYSE);

            service.release(event.id(), hold.id(), AYSE);

            assertThat(statuses()).containsOnly(SeatStatus.AVAILABLE);
            assertThat(service.hold(event.id(), List.of(seat(0)), ZEYNEP)).isNotNull();
        }

        /** Başkasının tutması yokmuş gibi: var olduğu sızmaz. */
        @Test
        void someoneElsesHoldIsNotFound() {
            SeatHold hold = service.hold(event.id(), List.of(seat(0)), AYSE);

            assertRejected(() -> service.release(event.id(), hold.id(), ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0012");
            assertThat(statuses().getFirst()).isEqualTo(SeatStatus.HELD);
        }

        @Test
        void anAdministratorReleasesAnyHold() {
            SeatHold hold = service.hold(event.id(), List.of(seat(0)), AYSE);

            service.release(event.id(), hold.id(), ADA);

            assertThat(statuses().getFirst()).isEqualTo(SeatStatus.AVAILABLE);
        }

        @Test
        void anUnknownOrExpiredHoldIsNotFound() {
            SeatHold hold = service.hold(event.id(), List.of(seat(0)), AYSE);
            HoldId unknown = HoldId.newId(NOW.toEpochMilli());

            assertRejected(() -> service.release(event.id(), unknown, AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
            clock.moveTo(hold.expiresAt());
            assertRejected(() -> service.release(event.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
        }

        @Test
        void aHoldOfAnotherEventIsNotFound() {
            SeatHold hold = service.hold(event.id(), List.of(seat(0)), AYSE);
            Event other = create(ORHAN);
            eventService.publish(other.id(), ANY, ORHAN);

            assertRejected(() -> service.release(other.id(), hold.id(), AYSE), Reason.NOT_FOUND, "INV-BUS-0012");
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
            SeatHold hold = service.hold(event.id(), List.of(seat(0), seat(1)), AYSE);

            assertThat(eventSeats.findHeldInDatabase(event.id(), hold.id(), NOW))
                    .contains(hold);
            assertThat(statuses().subList(0, 3))
                    .containsExactly(SeatStatus.HELD, SeatStatus.HELD, SeatStatus.AVAILABLE);
            assertRejected(
                    () -> service.hold(event.id(), List.of(seat(2), seat(1)), ZEYNEP), Reason.CONFLICT, "INV-BUS-0011");
            assertThat(statuses().get(2)).isEqualTo(SeatStatus.AVAILABLE);
        }

        /** Redis geri gelince de tablodaki tutma geçerli: tutmadan önce tablo okunur. */
        @Test
        void aDatabaseHoldStillCountsWhenTheStoreIsBack() {
            SeatHold hold = service.hold(event.id(), List.of(seat(0)), AYSE);
            store.up();

            assertRejected(() -> service.hold(event.id(), List.of(seat(0)), ZEYNEP), Reason.CONFLICT, "INV-BUS-0011");
            service.release(event.id(), hold.id(), AYSE);
            assertThat(service.hold(event.id(), List.of(seat(0)), ZEYNEP)).isNotNull();
        }

        @Test
        void aDatabaseHoldExpiresToo() {
            service.hold(event.id(), List.of(seat(0)), AYSE);

            clock.moveTo(NOW.plus(TTL));

            assertThat(statuses().getFirst()).isEqualTo(SeatStatus.AVAILABLE);
            assertThat(service.hold(event.id(), List.of(seat(0)), ZEYNEP)).isNotNull();
        }

        @Test
        void theHolderReleasesADatabaseHold() {
            SeatHold hold = service.hold(event.id(), List.of(seat(0)), AYSE);

            assertRejected(() -> service.release(event.id(), hold.id(), ZEYNEP), Reason.NOT_FOUND, "INV-BUS-0012");
            service.release(event.id(), hold.id(), AYSE);

            assertThat(statuses().getFirst()).isEqualTo(SeatStatus.AVAILABLE);
        }

        /** Tutma Redis'te olabilir; olup olmadığı bilinmiyor. "Bırakıldı" denmez. */
        @Test
        void aHoldThatIsNotInTheDatabaseCannotBeReleased() {
            store.up();
            SeatHold inRedis = service.hold(event.id(), List.of(seat(0)), AYSE);
            store.down();

            assertThatThrownBy(() -> service.release(event.id(), inRedis.id(), AYSE))
                    .isInstanceOfSatisfying(
                            SystemException.class,
                            failed -> assertThat(failed.code()).isEqualTo("INV-SYS-0001"));
        }

        /** Liste Redis'e bağlı değil; Redis'teki tutmalar o sırada görünmez. */
        @Test
        void theSeatsAreListedWithoutTheStoresHolds() {
            store.up();
            service.hold(event.id(), List.of(seat(0)), AYSE);
            store.down();

            assertThat(statuses()).containsOnly(SeatStatus.AVAILABLE);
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
}
