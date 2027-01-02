package com.reservation.booking.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Rezervasyonun sürümü (ADR-0082): yazılır, okunur, güncelleme bir önceki sürümle koşullu. Durum arada gidip aynı yere
 * dönse de (ödeme istendi, reddedildi, yeniden ödeme bekliyor) eski okumayla yapılan yazma tutmaz.
 */
@SpringBootTest
class BookingVersionIT {

    private static final UUID EVENT = UUID.fromString("019b2a00-0000-7000-8000-00000000b002");

    @Autowired
    private BookingRepository bookings;

    @Autowired
    private JdbcTemplate jdbc;

    private final List<UUID> written = new ArrayList<>();

    @AfterEach
    void removeTheTestRows() {
        for (UUID id : written) {
            jdbc.update("delete from booking_hold where booking_id = ?", id);
            jdbc.update("delete from booking where id = ?", id);
        }
    }

    @Test
    void theVersionIsWrittenAndReadBack() {
        Booking open = booking();
        assertThat(bookings.insert(open)).isTrue();

        assertThat(bookings.update(open.paying(), BookingStatus.PENDING_PAYMENT))
                .isTrue();

        assertThat(bookings.findById(open.id())).get().satisfies(read -> {
            assertThat(read.status()).isEqualTo(BookingStatus.PAYING);
            assertThat(read.version()).isEqualTo(2);
        });
    }

    /** Okuyup yazan (süre aşımı işi) arada olan iki yazmayı ezmez: durum aynı ama sürüm değil. */
    @Test
    void aStaleReadCannotOverwriteAStatusThatCameBack() {
        Booking open = booking();
        assertThat(bookings.insert(open)).isTrue();
        Booking paying = open.paying();
        assertThat(bookings.update(paying, BookingStatus.PENDING_PAYMENT)).isTrue();
        assertThat(bookings.update(paying.paymentFailed("card-declined"), BookingStatus.PAYING))
                .isTrue();

        assertThat(bookings.update(open.expired(), BookingStatus.PENDING_PAYMENT))
                .as("v1'den hesaplanan yazma, satır v3")
                .isFalse();

        assertThat(bookings.findById(open.id())).get().satisfies(read -> {
            assertThat(read.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
            assertThat(read.paymentFailure()).isEqualTo("card-declined");
            assertThat(read.version()).isEqualTo(3);
        });
    }

    /** Saklama süresi son değişiklikten sayılır (ADR-0109): her yazma anı yeniler. */
    @Test
    void everyChangeMovesTheMomentTheRetentionPeriodCountsFrom() {
        Booking open = booking();
        assertThat(bookings.insert(open)).isTrue();
        jdbc.update(
                "update booking set updated_at = '2015-01-01' where id = ?",
                open.id().value());

        assertThat(bookings.update(open.paying(), BookingStatus.PENDING_PAYMENT))
                .isTrue();

        assertThat(jdbc.queryForObject(
                        "select updated_at > now() - interval '1 minute' from booking where id = ?",
                        Boolean.class,
                        open.id().value()))
                .isTrue();
    }

    private Booking booking() {
        Instant now = Instant.now();
        BookingId id = BookingId.newId(now.toEpochMilli());
        written.add(id.value());
        UUID customer = UUID.randomUUID();
        UUID hold = UUID.randomUUID();
        HoldQuote quote = new HoldQuote(
                hold,
                customer,
                UUID.randomUUID(),
                Money.of(new BigDecimal("10.00"), "EUR"),
                now.plus(Duration.ofMinutes(10)));
        return Booking.open(id, customer, new HoldRef.Slot(EVENT, hold), quote, now);
    }
}
