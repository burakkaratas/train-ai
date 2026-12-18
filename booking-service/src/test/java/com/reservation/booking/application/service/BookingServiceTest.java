package com.reservation.booking.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.application.port.in.BookingCommands.Placement;
import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.application.port.out.InventoryHolds;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingPage;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.error.BusinessException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class BookingServiceTest {

    static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    static final UUID AYSE = UUID.randomUUID();
    static final UUID JOHN = UUID.randomUUID();
    static final Money PRICE = Money.of(new BigDecimal("750.00"), "TRY");

    final Bookings bookings = new Bookings();
    final Inventory inventory = new Inventory();
    final BookingService service = new BookingService(bookings, inventory, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aHoldIsBookedAtItsQuote() {
        HoldRef hold = inventory.held(AYSE);

        Placement placement = service.place(hold, AYSE);

        assertThat(placement.created()).isTrue();
        assertThat(placement.booking().price()).isEqualTo(PRICE);
        assertThat(placement.booking().expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(bookings.findByHold(hold.holdId())).contains(placement.booking());
        assertThat(inventory.asked).containsExactly(AYSE);
    }

    @Test
    void aRepeatedRequestReturnsTheBookingWithoutAskingInventory() {
        HoldRef hold = inventory.held(AYSE);
        Booking first = service.place(hold, AYSE).booking();

        Placement again = service.place(hold, AYSE);

        assertThat(again).isEqualTo(new Placement(first, false));
        assertThat(inventory.asked).hasSize(1);
    }

    @Test
    void anotherCustomersOrAnotherAddressesBookingIsNotFound() {
        HoldRef hold = inventory.held(AYSE);
        service.place(hold, AYSE);

        notFound(() -> service.place(hold, JOHN), "BKG-BUS-0001");
        notFound(() -> service.place(new HoldRef.Slot(UUID.randomUUID(), hold.holdId()), AYSE), "BKG-BUS-0001");
        assertThat(inventory.asked).hasSize(1);
    }

    /** Aynı anda gelen öbür istek önce yazdı: kazanan döner, yeni satır yok. */
    @Test
    void theConcurrentWinnerIsReturned() {
        HoldRef hold = inventory.held(AYSE);
        Booking winner =
                Booking.open(BookingId.newId(NOW.toEpochMilli()), AYSE, hold, inventory.quote(hold, AYSE), NOW);
        bookings.racing = winner;

        assertThat(service.place(hold, AYSE)).isEqualTo(new Placement(winner, false));
        assertThat(bookings.rows).containsOnlyKeys(winner.id());
    }

    @Test
    void theConcurrentWinnerOfAnotherCustomerIsNotFound() {
        HoldRef hold = inventory.held(AYSE);
        bookings.racing = Booking.open(
                BookingId.newId(NOW.toEpochMilli()),
                JOHN,
                hold,
                new HoldQuote(hold.holdId(), JOHN, PRICE, NOW.plus(Duration.ofMinutes(10))),
                NOW);

        notFound(() -> service.place(hold, AYSE), "BKG-BUS-0001");
    }

    @Test
    void aCustomerGetsOnlyTheirOwnBooking() {
        Booking booking = service.place(inventory.held(AYSE), AYSE).booking();

        assertThat(service.get(booking.id(), AYSE)).isEqualTo(booking);
        notFound(() -> service.get(booking.id(), JOHN), "BKG-BUS-0003");
        notFound(() -> service.get(BookingId.newId(NOW.toEpochMilli()), AYSE), "BKG-BUS-0003");
    }

    @Test
    void theListIsPagedWithACursor() {
        List<Booking> placed = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            placed.add(service.place(inventory.held(AYSE), AYSE).booking());
        }
        placed.sort(Comparator.comparing(booking -> booking.id().value()));
        service.place(inventory.held(JOHN), JOHN);

        BookingPage first = service.list(null, 2, AYSE);
        assertThat(first.items()).containsExactlyElementsOf(placed.subList(0, 2));
        assertThat(first.next()).isEqualTo(placed.get(1).id());
        BookingPage last = service.list(first.next(), 2, AYSE);
        assertThat(last.items()).containsExactly(placed.get(2));
        assertThat(last.next()).isNull();
        assertThat(service.list(null, 3, AYSE).next()).isNull();
    }

    private static void notFound(Runnable call, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failed -> assertThat(failed.code()).isEqualTo(code));
    }

    /** Bellekte depo; {@link #racing} doluysa ilk yazma "başkası önce yazdı" gibi davranır. */
    static class Bookings implements BookingRepository {

        final Map<BookingId, Booking> rows = new LinkedHashMap<>();

        @Nullable
        Booking racing;

        @Override
        public boolean insert(Booking booking) {
            Booking winner = racing;
            if (winner != null) {
                rows.put(winner.id(), winner);
                racing = null;
                return false;
            }
            if (findByHold(booking.hold().holdId()).isPresent()) {
                return false;
            }
            rows.put(booking.id(), booking);
            return true;
        }

        @Override
        public Optional<Booking> findById(BookingId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<Booking> findByHold(UUID holdId) {
            return rows.values().stream()
                    .filter(booking -> booking.hold().holdId().equals(holdId))
                    .findFirst();
        }

        @Override
        public List<Booking> listByCustomer(UUID customerId, @Nullable BookingId after, int limit) {
            return rows.values().stream()
                    .filter(booking -> booking.customerId().equals(customerId))
                    .filter(booking -> after == null || booking.id().value().compareTo(after.value()) > 0)
                    .sorted(Comparator.comparing(booking -> booking.id().value()))
                    .limit(limit)
                    .toList();
        }
    }

    /** Sahte inventory: tuttuğu tutmalar için teklif verir, kimin adına sorulduğunu yazar. */
    static class Inventory implements InventoryHolds {

        final Map<UUID, UUID> holders = new LinkedHashMap<>();
        final List<UUID> asked = new ArrayList<>();

        HoldRef held(UUID holder) {
            HoldRef hold = new HoldRef.Slot(UUID.randomUUID(), UUID.randomUUID());
            holders.put(hold.holdId(), holder);
            return hold;
        }

        @Override
        public HoldQuote quote(HoldRef hold, UUID holderId) {
            asked.add(holderId);
            if (!holderId.equals(holders.get(hold.holdId()))) {
                throw Booking.holdNotFound(hold);
            }
            return new HoldQuote(hold.holdId(), holderId, PRICE, NOW.plus(Duration.ofMinutes(10)));
        }
    }
}
