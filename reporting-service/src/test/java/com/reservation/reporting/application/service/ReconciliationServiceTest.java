package com.reservation.reporting.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ApiCallException;
import com.reservation.reporting.application.port.out.OwnerTotals;
import com.reservation.reporting.application.port.out.ReconciliationLock;
import com.reservation.reporting.application.port.out.ReconciliationReadModel;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.DailyTotal;
import com.reservation.reporting.domain.Reconciliation;
import com.reservation.reporting.domain.ReportScope;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Günlük mutabakat (ADR-0087): elle tetiklenen gün hemen karşılaştırılır; zamanlanmış tur dünü kilidi alan kopyada,
 * uyuşmayanı bir bekleyişten sonra bir kez daha karşılaştırır; sahibe ulaşılamayan kaynak atlanır.
 */
class ReconciliationServiceTest {

    /** Saat 24 Aralık gece, dün 23 Aralık. */
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-24T03:00:00Z"), ZoneOffset.UTC);

    static final LocalDate YESTERDAY = LocalDate.of(2026, 12, 23);

    static final DailyTotal THREE = new DailyTotal("CONFIRMED", "TRY", 3, new BigDecimal("900.00"));
    static final DailyTotal TWO = new DailyTotal("CONFIRMED", "TRY", 2, new BigDecimal("600.00"));
    static final DailyTotal CAPTURED = new DailyTotal("CAPTURED", "TRY", 1, new BigDecimal("300.00"));

    final Owners owners = new Owners();
    final ReadModel readModel = new ReadModel();
    final Lock lock = new Lock();
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final List<Duration> pauses = new ArrayList<>();
    final ReconciliationService service = new ReconciliationService(
            owners,
            readModel,
            lock,
            new ReconciliationMetrics(OpenTelemetrySdk.builder()
                    .setMeterProvider(SdkMeterProvider.builder()
                            .registerMetricReader(reader)
                            .build())
                    .build()),
            CLOCK,
            Duration.ofMinutes(1),
            pauses::add);

    @Test
    void aDayIsReconciledForBothSourcesAtOnce() {
        owners.bookings = List.of(THREE);
        owners.payments = List.of(CAPTURED);
        readModel.bookings.add(List.of(TWO));
        readModel.payments.add(List.of(CAPTURED));

        List<Reconciliation> results = service.reconcile(YESTERDAY);

        assertThat(results)
                .extracting(Reconciliation::source)
                .containsExactly(ChangeSource.BOOKING, ChangeSource.PAYMENT);
        assertThat(results).extracting(Reconciliation::matches).containsExactly(false, true);
        assertThat(owners.days).containsOnly(YESTERDAY);
        assertThat(readModel.scopes).containsExactly(new ReportScope.Everyone(), new ReportScope.Everyone());
        assertThat(pauses).isEmpty();
        assertThat(lock.days).isEmpty();
        assertThat(mismatches()).containsExactlyInAnyOrderEntriesOf(Map.of("booking", 1L, "payment", 0L));
        assertThat(reconciliations())
                .containsExactlyInAnyOrderEntriesOf(Map.of("booking mismatch", 1L, "payment match", 1L));
    }

    /** Elle tetiklemede sahibin hatası çağırana gider (502). */
    @Test
    void anUnreachableOwnerFailsAManualReconciliation() {
        owners.unavailable = true;

        assertThatThrownBy(() -> service.reconcile(YESTERDAY)).isInstanceOf(ApiCallException.class);
    }

    @Test
    void theScheduledRoundReconcilesYesterdayUnderItsLock() {
        owners.bookings = List.of(TWO);
        owners.payments = List.of(CAPTURED);
        readModel.bookings.add(List.of(TWO));
        readModel.payments.add(List.of(CAPTURED));

        service.reconcileYesterday();

        assertThat(lock.days).containsExactly(YESTERDAY);
        assertThat(owners.days).containsOnly(YESTERDAY);
        assertThat(pauses).isEmpty();
        assertThat(reconciliations())
                .containsExactlyInAnyOrderEntriesOf(Map.of("booking match", 1L, "payment match", 1L));
    }

    @Test
    void anotherInstanceHoldingTheDayMeansNothingIsCompared() {
        lock.free = false;

        service.reconcileYesterday();

        assertThat(lock.days).containsExactly(YESTERDAY);
        assertThat(owners.days).isEmpty();
        assertThat(reader.collectAllMetrics()).isEmpty();
    }

    /** Yolda olan olay: ilk karşılaştırma uyuşmaz, bir dakika sonra uyuşur; geçici fark metriğe girmez. */
    @Test
    void aTransientDifferenceIsComparedOnceMoreAfterTheDelay() {
        owners.bookings = List.of(THREE);
        readModel.bookings.add(List.of(TWO));
        readModel.bookings.add(List.of(THREE));

        service.reconcileYesterday();

        assertThat(pauses).containsExactly(Duration.ofMinutes(1));
        assertThat(mismatches()).containsEntry("booking", 0L);
        assertThat(reconciliations()).containsEntry("booking match", 1L).doesNotContainKey("booking mismatch");
    }

    /** İkinci karşılaştırma da uyuşmazsa fark gerçek: metrik uyuşmayan grup sayısını gösterir. */
    @Test
    void aLastingDifferenceIsAMismatch() {
        owners.bookings = List.of(THREE);
        readModel.bookings.add(List.of(TWO));
        readModel.bookings.add(List.of(TWO));

        service.reconcileYesterday();

        assertThat(pauses).hasSize(1);
        assertThat(mismatches()).containsEntry("booking", 1L);
        assertThat(reconciliations()).containsEntry("booking mismatch", 1L);
    }

    /** Sahibe ulaşılamayan kaynak atlanır, öbürü karşılaştırılır; tur düşmez. */
    @Test
    void anUnreachableOwnerIsSkippedInTheScheduledRound() {
        owners.unavailable = true;

        service.reconcileYesterday();

        assertThat(reconciliations())
                .containsExactlyInAnyOrderEntriesOf(Map.of("booking unavailable", 1L, "payment unavailable", 1L));
        assertThat(mismatches()).isEmpty();
    }

    /** Bekleyiş kesilirse tur sessizce biter, kesilme işareti korunur. */
    @Test
    void anInterruptedPauseEndsTheRound() {
        ReconciliationService interrupted = new ReconciliationService(
                owners,
                readModel,
                lock,
                new ReconciliationMetrics(OpenTelemetrySdk.builder().build()),
                CLOCK,
                Duration.ofMinutes(1),
                _ -> {
                    throw new InterruptedException();
                });
        owners.bookings = List.of(THREE);
        readModel.bookings.add(List.of(TWO));

        interrupted.reconcileYesterday();

        assertThat(Thread.interrupted()).isTrue();
    }

    private Map<String, Long> mismatches() {
        return points(ReconciliationMetrics.MISMATCHES).stream()
                .collect(Collectors.toMap(
                        point -> point.getAttributes().get(ReconciliationMetrics.SOURCE), LongPointData::getValue));
    }

    private Map<String, Long> reconciliations() {
        return points(ReconciliationMetrics.RECONCILIATIONS).stream()
                .collect(Collectors.toMap(ReconciliationServiceTest::label, LongPointData::getValue));
    }

    private static String label(LongPointData point) {
        Attributes attributes = point.getAttributes();
        return attributes.get(ReconciliationMetrics.SOURCE) + " " + attributes.get(ReconciliationMetrics.OUTCOME);
    }

    private List<LongPointData> points(String name) {
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(name))
                .flatMap(ReconciliationServiceTest::longPoints)
                .toList();
    }

    private static java.util.stream.Stream<LongPointData> longPoints(MetricData metric) {
        return Optional.of(metric)
                .map(data -> switch (data.getType()) {
                    case LONG_GAUGE -> data.getLongGaugeData().getPoints();
                    case LONG_SUM -> data.getLongSumData().getPoints();
                    default -> List.<LongPointData>of();
                })
                .orElseThrow()
                .stream();
    }

    static final class Owners implements OwnerTotals {

        List<DailyTotal> bookings = List.of();
        List<DailyTotal> payments = List.of();
        boolean unavailable;
        final List<LocalDate> days = new ArrayList<>();

        @Override
        public List<DailyTotal> bookings(LocalDate day) {
            return answer(day, bookings);
        }

        @Override
        public List<DailyTotal> payments(LocalDate day) {
            return answer(day, payments);
        }

        private List<DailyTotal> answer(LocalDate day, List<DailyTotal> totals) {
            if (unavailable) {
                throw new ApiCallException("PLT-API-0001", null, "booking-service");
            }
            days.add(day);
            return totals;
        }
    }

    /** Her çağrıda sıradaki yanıt; sıra biterse son yanıt. */
    static final class ReadModel implements ReconciliationReadModel {

        final Deque<List<DailyTotal>> bookings = new ArrayDeque<>();
        final Deque<List<DailyTotal>> payments = new ArrayDeque<>();

        final List<ReportScope> scopes = new ArrayList<>();

        @Override
        public List<DailyTotal> bookings(ReportScope scope, LocalDate day) {
            scopes.add(scope);
            return next(bookings);
        }

        @Override
        public List<DailyTotal> payments(ReportScope scope, LocalDate day) {
            scopes.add(scope);
            return next(payments);
        }

        private static List<DailyTotal> next(Deque<List<DailyTotal>> answers) {
            if (answers.isEmpty()) {
                return List.of();
            }
            return answers.size() == 1 ? answers.getFirst() : answers.removeFirst();
        }
    }

    static final class Lock implements ReconciliationLock {

        boolean free = true;
        final List<LocalDate> days = new ArrayList<>();

        @Override
        public boolean acquire(LocalDate day) {
            days.add(day);
            return free;
        }
    }
}
