package com.reservation.booking.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BookingTest {

    static final Instant NOW = Instant.parse("2026-12-18T10:00:00.123456789Z");
    static final UUID CUSTOMER = UUID.randomUUID();
    static final HoldRef HOLD = new HoldRef.Slot(UUID.randomUUID(), UUID.randomUUID());
    static final Money PRICE = Money.of(new BigDecimal("750.00"), "TRY");
    static final Instant EXPIRES = NOW.plus(Duration.ofMinutes(10));

    @Test
    void aBookingTakesThePriceAndTheExpiryOfTheQuote() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PRICE, EXPIRES));

        assertThat(booking.price()).isEqualTo(PRICE);
        assertThat(booking.expiresAt()).isEqualTo(EXPIRES);
        assertThat(booking.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(booking.createdAt()).isEqualTo(Instant.parse("2026-12-18T10:00:00.123456Z"));
    }

    @Test
    void aQuoteOfAnotherHoldOrCustomerOpensNothing() {
        notFound(new HoldQuote(UUID.randomUUID(), CUSTOMER, PRICE, EXPIRES));
        notFound(new HoldQuote(HOLD.holdId(), UUID.randomUUID(), PRICE, EXPIRES));
    }

    @Test
    void aPendingBookingExpiresWithItsHold() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PRICE, EXPIRES));

        assertThat(booking.statusAt(EXPIRES.minusNanos(1))).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(booking.statusAt(EXPIRES)).isEqualTo(BookingStatus.EXPIRED);
        Booking expired =
                new Booking(booking.id(), CUSTOMER, HOLD, PRICE, BookingStatus.EXPIRED, EXPIRES, booking.createdAt());
        assertThat(expired.statusAt(NOW)).isEqualTo(BookingStatus.EXPIRED);
    }

    @Test
    void anIdReadsAsItsUuid() {
        BookingId id = BookingId.newId(NOW.toEpochMilli());

        assertThat(id).hasToString(id.value().toString());
        assertThat(UuidV7.epochMillis(id.value())).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void theSameRequestIsTheSameCustomerAndAddress() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PRICE, EXPIRES));

        assertThat(booking.isTheSameRequest(CUSTOMER, HOLD)).isTrue();
        assertThat(booking.isTheSameRequest(UUID.randomUUID(), HOLD)).isFalse();
        assertThat(booking.isTheSameRequest(CUSTOMER, new HoldRef.Slot(UUID.randomUUID(), HOLD.holdId())))
                .isFalse();
    }

    private static Booking open(HoldQuote quote) {
        return Booking.open(BookingId.newId(NOW.toEpochMilli()), CUSTOMER, HOLD, quote, NOW);
    }

    private static void notFound(HoldQuote quote) {
        assertThatThrownBy(() -> open(quote))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failed -> assertThat(failed.code()).isEqualTo("BKG-BUS-0001"));
    }
}
