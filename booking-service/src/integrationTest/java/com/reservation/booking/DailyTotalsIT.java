package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Günün toplamları (ADR-0087): okuma modelinin mutabakatı için, yalnızca servis hesabı. Rezervasyonlar yarına açılır
 * (kimlik yarının zamanıyla): başka testin rezervasyonu o güne düşmez, sayılar kesin.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class DailyTotalsIT {

    record Total(String status, String currency, long count, BigDecimal amount) {}

    record Totals(LocalDate day, List<Total> totals) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    BookingRepository bookings;

    final String reporting = ReservationKeycloak.serviceToken("reporting-service");

    @Test
    void theDayIsSummedByStatusAndCurrencyFromTheIdentifiers() {
        LocalDate day = LocalDate.now(ZoneOffset.UTC).plusDays(1);
        Instant opening = day.atStartOfDay(ZoneOffset.UTC).toInstant();
        open(opening, "250.00", "TRY");
        open(opening.plus(12, ChronoUnit.HOURS), "350.00", "TRY");
        open(opening.plus(23, ChronoUnit.HOURS).plusMillis(3_599_999), "40.00", "EUR");
        // Ertesi günün ilk milisaniyesi: aralık yarı açık, sayılmaz.
        open(opening.plus(1, ChronoUnit.DAYS), "999.00", "TRY");

        Totals totals = totals(day);

        assertThat(totals.day()).isEqualTo(day);
        assertThat(totals.totals())
                .containsExactly(
                        new Total("PENDING_PAYMENT", "EUR", 1, new BigDecimal("40.00")),
                        new Total("PENDING_PAYMENT", "TRY", 2, new BigDecimal("600.00")));
    }

    @Test
    void aDayWithoutBookingsHasNoRows() {
        assertThat(totals(LocalDate.of(2001, 1, 1)).totals()).isEmpty();
    }

    @Test
    void onlyAServiceAccountReadsTheTotals() {
        client.get()
                .uri("/api/v1/bookings/daily-totals?day=2026-12-23")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isForbidden();
        client.get()
                .uri("/api/v1/bookings/daily-totals?day=2026-12-23")
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    @Test
    void theDayMustBeAnIsoDate() {
        client.get()
                .uri("/api/v1/bookings/daily-totals?day=23.12.2026")
                .headers(headers -> headers.setBearerAuth(reporting))
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    private Totals totals(LocalDate day) {
        Totals totals = client.get()
                .uri("/api/v1/bookings/daily-totals?day={day}", day)
                .headers(headers -> headers.setBearerAuth(reporting))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Totals.class)
                .returnResult()
                .getResponseBody();
        assertThat(totals).isNotNull();
        return totals;
    }

    private void open(Instant at, String amount, String currency) {
        UUID customer = UUID.randomUUID();
        HoldRef hold = new HoldRef.Slot(UUID.randomUUID(), UUID.randomUUID());
        HoldQuote quote = new HoldQuote(
                hold.holdId(),
                customer,
                UUID.randomUUID(),
                new Money(new BigDecimal(amount), Currency.getInstance(currency)),
                at.plus(15, ChronoUnit.MINUTES));
        Booking booking = Booking.open(BookingId.newId(at.toEpochMilli()), customer, Contact.NONE, hold, quote, at);
        assertThat(bookings.insert(booking)).isTrue();
    }
}
