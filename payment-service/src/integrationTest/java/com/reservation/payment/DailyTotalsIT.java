package com.reservation.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.payment.application.port.out.PaymentRepository;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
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
 * Günün toplamları (ADR-0087): son değişikliği günde olan sonuçlanmış ödemeler, yalnızca servis hesabı. Ödemeler yarına
 * yazılır: başka testin ödemesi o güne düşmez, sayılar kesin.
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
    PaymentRepository payments;

    final String reporting = ReservationKeycloak.serviceToken("reporting-service");

    @Test
    void settledPaymentsAreSummedByTheDayOfTheirLastChange() {
        LocalDate day = LocalDate.now(ZoneOffset.UTC).plusDays(1);
        Instant start = day.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant yesterday = start.minus(1, ChronoUnit.HOURS);
        settle(start.plus(1, ChronoUnit.HOURS), "300.00", PaymentStatus.CAPTURED);
        settle(start.plus(2, ChronoUnit.HOURS), "200.00", PaymentStatus.CAPTURED);
        settle(start.plus(3, ChronoUnit.HOURS), "90.00", PaymentStatus.DECLINED);
        // Önceki gün alınıp bu gün iade edilen: son değişikliğin günü, iade olarak.
        Payment refunded = settle(yesterday, "120.00", PaymentStatus.CAPTURED);
        assertThat(payments.update(refunded.refunded(start.plus(4, ChronoUnit.HOURS)), PaymentStatus.CAPTURED))
                .isTrue();
        // Bekleyen sayılmaz; ertesi günün ilk anı aralığın dışında.
        pending(start.plus(5, ChronoUnit.HOURS), "70.00");
        settle(start.plus(1, ChronoUnit.DAYS), "999.00", PaymentStatus.CAPTURED);

        // Üyelik ücreti sayılmaz (ADR-0104): okuma modeline gitmez, mutabakat sapma bulurdu.
        Payment fee = pending(
                start.plus(6, ChronoUnit.HOURS), "50.00", new PaymentSubject.MembershipPeriod(UUID.randomUUID(), 1));
        assertThat(payments.update(fee.captured("ref-fee", start.plus(6, ChronoUnit.HOURS)), PaymentStatus.PENDING))
                .isTrue();

        Totals totals = totals(day);

        assertThat(totals.day()).isEqualTo(day);
        assertThat(totals.totals())
                .containsExactly(
                        new Total("CAPTURED", "TRY", 2, new BigDecimal("500.00")),
                        new Total("DECLINED", "TRY", 1, new BigDecimal("90.00")),
                        new Total("REFUNDED", "TRY", 1, new BigDecimal("120.00")));
    }

    @Test
    void onlyAServiceAccountReadsTheTotals() {
        client.get()
                .uri("/api/v1/payments/daily-totals?day=2026-12-23")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    private Totals totals(LocalDate day) {
        Totals totals = client.get()
                .uri("/api/v1/payments/daily-totals?day={day}", day)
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

    private Payment pending(Instant at, String amount) {
        return pending(at, amount, new PaymentSubject.Booking(UUID.randomUUID()));
    }

    private Payment pending(Instant at, String amount, PaymentSubject subject) {
        Payment payment = Payment.pending(
                PaymentId.newId(at.toEpochMilli()),
                subject,
                UUID.randomUUID(),
                UUID.randomUUID(),
                Money.of(new BigDecimal(amount), "TRY"),
                "card",
                null,
                at);
        assertThat(payments.insert(payment)).isTrue();
        return payment;
    }

    private Payment settle(Instant at, String amount, PaymentStatus status) {
        Payment pending = pending(at, amount);
        Payment settled = status == PaymentStatus.CAPTURED
                ? pending.captured("ref-" + UUID.randomUUID(), at)
                : pending.declined("INSUFFICIENT_FUNDS", at);
        assertThat(payments.update(settled, PaymentStatus.PENDING)).isTrue();
        return settled;
    }
}
