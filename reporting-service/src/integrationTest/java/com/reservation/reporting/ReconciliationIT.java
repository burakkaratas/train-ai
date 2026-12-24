package com.reservation.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.MetricsTestConfiguration;
import com.reservation.platform.test.ReservationKeycloak;
import com.reservation.reporting.application.port.in.ChangeIngest;
import com.reservation.reporting.application.port.out.ReconciliationLock;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.PaymentOutcome;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Günlük mutabakat, uçtan uca (ADR-0087): gerçek ClickHouse (olaylar yazma yolundan, {@link ChangeIngest}), Redis ve
 * Keycloak; booking ve payment sahte ({@link FakeOwners}), istek ağdan servis token'ıyla geçer. Her test 2040'tan
 * rastgele bir günü kullanır: başka testin satırı o güne düşmez, sayılar kesin.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.DEFINED_PORT,
        properties = {"spring.kafka.listener.auto-startup=false", "reporting.reconciliation.recheck-delay=0s"})
@AutoConfigureRestTestClient
@Import({FakeOwners.class, MetricsTestConfiguration.class})
class ReconciliationIT {

    private static final int PORT = freePort();

    private static final UUID PROVIDER = UUID.randomUUID();

    record Difference(
            String status,
            String currency,
            long ownerCount,
            long readModelCount,
            BigDecimal ownerAmount,
            BigDecimal readModelAmount) {}

    record Source(String source, boolean matches, List<Difference> differences) {}

    record Result(LocalDate day, List<Source> sources) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("server.port", () -> PORT);
        registry.add("spring.http.serviceclient.booking.base-url", () -> "http://localhost:" + PORT);
        registry.add("spring.http.serviceclient.payment.base-url", () -> "http://localhost:" + PORT);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    ChangeIngest ingest;

    @Autowired
    FakeOwners.Answers owners;

    @Autowired
    MetricsTestConfiguration.RecordedMetrics metrics;

    @Autowired
    StringRedisTemplate redis;

    final String ada = ReservationKeycloak.accessToken("ada");
    final LocalDate day =
            LocalDate.of(2040, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(3000));
    final Instant start = day.atStartOfDay(ZoneOffset.UTC).toInstant();

    @BeforeEach
    void readModel() {
        UUID confirmed = UUID.randomUUID();
        ingest.bookings(List.of(
                booking(confirmed, BookingStatus.PENDING_PAYMENT, "300.00", "TRY", start.plusSeconds(60), 1),
                booking(UUID.randomUUID(), BookingStatus.CONFIRMED, "200.00", "TRY", start.plusSeconds(120), 3),
                booking(UUID.randomUUID(), BookingStatus.EXPIRED, "40.00", "EUR", start.plusSeconds(86_399), 2),
                // Ertesi günün ilk saniyesi: aralık yarı açık, sayılmaz.
                booking(UUID.randomUUID(), BookingStatus.CONFIRMED, "999.00", "TRY", start.plusSeconds(86_400), 3)));
        // Aynı rezervasyonun yeni sürümü ayrı bir partide: FINAL son durumu sayar.
        ingest.bookings(
                List.of(booking(confirmed, BookingStatus.CONFIRMED, "300.00", "TRY", start.plusSeconds(60), 3)));

        UUID refundedNextDay = UUID.randomUUID();
        UUID refundedToday = UUID.randomUUID();
        UUID republished = UUID.randomUUID();
        ingest.payments(List.of(
                payment(republished, 1, PaymentOutcome.CAPTURED, "500.00", start.plusSeconds(600)),
                payment(UUID.randomUUID(), 1, PaymentOutcome.DECLINED, "90.00", start.plusSeconds(700)),
                payment(refundedToday, 1, PaymentOutcome.CAPTURED, "120.00", start.minusSeconds(3600)),
                payment(refundedToday, 2, PaymentOutcome.REFUNDED, "120.00", start.plusSeconds(800)),
                payment(refundedNextDay, 1, PaymentOutcome.CAPTURED, "70.00", start.plusSeconds(900)),
                payment(refundedNextDay, 2, PaymentOutcome.REFUNDED, "70.00", start.plusSeconds(86_400 + 900))));
        // Tekrar gelen istek sonucu yeniden yayınlar (aynı sürüm, yeni olay kimliği): bir kez sayılır.
        ingest.payments(List.of(payment(republished, 1, PaymentOutcome.CAPTURED, "500.00", start.plusSeconds(600))));

        owners.failing = false;
        owners.bookings.put(
                day,
                List.of(
                        new FakeOwners.Total("CONFIRMED", "TRY", 2, new BigDecimal("500.00")),
                        new FakeOwners.Total("EXPIRED", "EUR", 1, new BigDecimal("40.00"))));
        owners.payments.put(
                day,
                List.of(
                        new FakeOwners.Total("CAPTURED", "TRY", 1, new BigDecimal("500.00")),
                        new FakeOwners.Total("DECLINED", "TRY", 1, new BigDecimal("90.00")),
                        new FakeOwners.Total("REFUNDED", "TRY", 1, new BigDecimal("120.00"))));
    }

    /**
     * Okuma modeli sahipleriyle aynı tanımla sayar: rezervasyonun son sürümü, ödemenin son sürümü ve onun günü, tekrar
     * gelen olay bir kez. İki taraf tutarlı; sahipler reporting'in servis hesabıyla çağrıldı.
     */
    @Test
    void theReadModelMatchesItsOwnersForTheDay() {
        Result result = reconcile(day);

        assertThat(result.day()).isEqualTo(day);
        assertThat(result.sources())
                .containsExactly(new Source("booking", true, List.of()), new Source("payment", true, List.of()));
        assertThat(owners.callers)
                .containsEntry("booking", "reporting-service")
                .containsEntry("payment", "reporting-service");
        assertThat(mismatches("booking")).isZero();
    }

    /** Bilerek kaybedilmiş olay: sahipte üç onaylı rezervasyon, okuma modelinde iki. Uyuşmazlık metriği yükselir. */
    @Test
    void aLostEventRaisesTheMismatchMetric() {
        owners.bookings.put(
                day,
                List.of(
                        new FakeOwners.Total("CONFIRMED", "TRY", 3, new BigDecimal("650.00")),
                        new FakeOwners.Total("EXPIRED", "EUR", 1, new BigDecimal("40.00"))));

        Result result = reconcile(day);

        assertThat(result.sources().getFirst().differences())
                .containsExactly(
                        new Difference("CONFIRMED", "TRY", 3, 2, new BigDecimal("650.00"), new BigDecimal("500.00")));
        assertThat(result.sources().get(1).matches()).isTrue();
        assertThat(mismatches("booking")).isEqualTo(1);
        assertThat(mismatches("payment")).isZero();
    }

    /** Sahip hata dönerse elle tetikleme 502 ile düşer (platformun çevirisi). */
    @Test
    void aFailingOwnerIsABadGateway() {
        owners.failing = true;

        client.post()
                .uri("/api/v1/reports/reconciliations?day={day}", day)
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-API-0002");
    }

    @Test
    void onlyAnAdministratorReconciles() {
        client.post()
                .uri("/api/v1/reports/reconciliations?day={day}", day)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    /** Günün kilidi Redis'te: ilk kopya alır, ikincisi alamaz; anahtar iki gün sonra silinir. */
    @Test
    void theDayIsLockedOnceAcrossInstances(@Autowired ReconciliationLock lock) {
        assertThat(lock.acquire(day)).isTrue();
        assertThat(lock.acquire(day)).isFalse();
        assertThat(lock.acquire(day.plusDays(1))).isTrue();

        Long ttl = redis.getExpire("reporting:reconciliation:" + day);
        assertThat(ttl).isNotNull();
        assertThat(Duration.ofSeconds(ttl)).isBetween(Duration.ofDays(2).minusMinutes(1), Duration.ofDays(2));
    }

    private Result reconcile(LocalDate day) {
        Result result = client.post()
                .uri("/api/v1/reports/reconciliations?day={day}", day)
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Result.class)
                .returnResult()
                .getResponseBody();
        assertThat(result).isNotNull();
        return result;
    }

    private long mismatches(String source) {
        return metrics.collect().stream()
                .filter(metric -> metric.getName().equals("reservation.reporting.reconciliation.mismatches"))
                .map(MetricData::getLongGaugeData)
                .flatMap(data -> data.getPoints().stream())
                .filter(point -> source.equals(point.getAttributes().get(AttributeKey.stringKey("reporting.source"))))
                .mapToLong(LongPointData::getValue)
                .findFirst()
                .orElseThrow();
    }

    private static BookingChange booking(
            UUID id, BookingStatus status, String amount, String currency, Instant createdAt, long version) {
        return new BookingChange(
                new BookingRow(
                        id,
                        // Sağlayıcı sabit: tablonun anahtarı (provider_id, booking_id), sürümler aynı satırda birleşir.
                        PROVIDER,
                        status,
                        AllocationKind.SLOT,
                        UUID.randomUUID(),
                        null,
                        null,
                        new BigDecimal(amount),
                        currency,
                        createdAt,
                        createdAt.plusSeconds(900),
                        createdAt.plusSeconds(version)),
                version,
                UUID.randomUUID());
    }

    private static PaymentChange payment(
            UUID id, long version, PaymentOutcome outcome, String amount, Instant occurredAt) {
        @Nullable String reason = outcome == PaymentOutcome.DECLINED ? "INSUFFICIENT_FUNDS" : null;
        return new PaymentChange(
                id,
                UUID.randomUUID(),
                UUID.randomUUID(),
                outcome,
                new BigDecimal(amount),
                "TRY",
                reason,
                occurredAt,
                version,
                UUID.randomUUID());
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
