package com.reservation.reporting.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.reporting.application.port.out.ReadModelWriter;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.CatalogStatus;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.MembershipChange;
import com.reservation.reporting.domain.MembershipFee;
import com.reservation.reporting.domain.MembershipState;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.PaymentOutcome;
import com.reservation.reporting.domain.SaleChange;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.HistogramPointData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Partinin yazılması (ADR-0082, ADR-0083): önce değişiklikler, sonra su seviyesi partinin en yeni anına; boş parti yazmaz. */
class ChangeIngestServiceTest {

    static final Instant T0 = Instant.parse("2026-12-23T10:00:00Z");

    final RecordingWriter writer = new RecordingWriter();
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final IngestMetrics metrics = new IngestMetrics(
            OpenTelemetrySdk.builder()
                    .setMeterProvider(SdkMeterProvider.builder()
                            .registerMetricReader(reader)
                            .build())
                    .build(),
            Clock.fixed(T0.plusSeconds(10), ZoneOffset.UTC));
    final ChangeIngestService service = new ChangeIngestService(writer, metrics);

    /**
     * Tazelik (ADR-0087): yazılan her olayın gecikmesi (yazma anı − olayın anı) kaynağın histogramına; saati ileride
     * olan üreticinin olayı sıfır sayılır.
     */
    @Test
    void everyWrittenEventRecordsItsDelayUnderItsSource() {
        service.bookings(List.of(booking(T0), booking(T0.plusSeconds(4)), booking(T0.plusSeconds(30))));
        service.payments(List.of(payment(T0.plusSeconds(9))));

        HistogramPointData bookings = delay("booking");
        assertThat(bookings.getCount()).isEqualTo(3);
        assertThat(bookings.getSum()).isEqualTo(16.0);
        assertThat(bookings.getMin()).isZero();
        assertThat(bookings.getMax()).isEqualTo(10.0);
        assertThat(bookings.getBoundaries()).isEqualTo(IngestMetrics.BUCKETS);
        assertThat(delay("payment").getSum()).isEqualTo(1.0);
    }

    /** Yazılamayan parti ölçülmez: gecikme yalnızca okuma modeline varan olayın. */
    @Test
    void aFailedWriteRecordsNoDelay() {
        writer.failing = true;

        assertThatThrownBy(() -> service.sales(List.of(sale(T0)))).isInstanceOf(IllegalArgumentException.class);

        assertThat(reader.collectAllMetrics()).isEmpty();
    }

    private HistogramPointData delay(String source) {
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(IngestMetrics.DELAY))
                .flatMap(metric -> metric.getHistogramData().getPoints().stream())
                .filter(point -> source.equals(point.getAttributes().get(IngestMetrics.SOURCE)))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void bookingsAreWrittenThenTheWatermarkMovesToTheNewestEvent() {
        List<BookingChange> changes = List.of(booking(T0.plusSeconds(5)), booking(T0.plusSeconds(9)), booking(T0));

        service.bookings(changes);

        assertThat(writer.calls).containsExactly("bookings 3", "advance BOOKING " + T0.plusSeconds(9));
    }

    @Test
    void paymentsAreWrittenThenTheirOwnWatermarkMoves() {
        service.payments(List.of(payment(T0.plusSeconds(1)), payment(T0.plusSeconds(3))));

        assertThat(writer.calls).containsExactly("payments 2", "advance PAYMENT " + T0.plusSeconds(3));
    }

    @Test
    void catalogChangesMoveTheCatalogWatermark() {
        service.catalog(List.of(resource(T0.plusSeconds(4)), event(T0.plusSeconds(2))));

        assertThat(writer.calls).containsExactly("catalog 2", "advance CATALOG " + T0.plusSeconds(4));
    }

    @Test
    void salesMoveTheSaleWatermarkToTheNewestSale() {
        service.sales(List.of(sale(T0.plusSeconds(7)), sale(T0.plusSeconds(8)), sale(T0)));

        assertThat(writer.calls).containsExactly("sales 3", "advance SALE " + T0.plusSeconds(8));
    }

    /** Üyelik ve ücreti iki topic, iki su seviyesi (ADR-0107). */
    @Test
    void membershipsAndTheirFeesMoveTheirOwnWatermarks() {
        service.memberships(List.of(membership(T0.plusSeconds(6)), membership(T0)));
        service.membershipFees(List.of(fee(T0.plusSeconds(2)), fee(T0.plusSeconds(3))));

        assertThat(writer.calls)
                .containsExactly(
                        "memberships 2",
                        "advance MEMBERSHIP " + T0.plusSeconds(6),
                        "fees 2",
                        "advance MEMBERSHIP_PAYMENT " + T0.plusSeconds(3));
    }

    @Test
    void anEmptyBatchWritesNothing() {
        service.bookings(List.of());
        service.payments(List.of());
        service.catalog(List.of());
        service.sales(List.of());
        service.memberships(List.of());
        service.membershipFees(List.of());

        assertThat(writer.calls).isEmpty();
    }

    private static BookingChange booking(Instant at) {
        return new BookingChange(
                new BookingRow(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        BookingStatus.PENDING_PAYMENT,
                        AllocationKind.SLOT,
                        UUID.randomUUID(),
                        null,
                        null,
                        BigDecimal.TEN,
                        "TRY",
                        T0,
                        T0.plusSeconds(600),
                        at),
                1,
                UUID.randomUUID());
    }

    private static PaymentChange payment(Instant at) {
        return new PaymentChange(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                PaymentOutcome.CAPTURED,
                BigDecimal.TEN,
                "TRY",
                null,
                at,
                2,
                UUID.randomUUID());
    }

    private static CatalogChange resource(Instant at) {
        return new CatalogChange.ResourceDefined(
                UUID.randomUUID(),
                UUID.randomUUID(),
                List.of(new CatalogChange.SectionCapacity("A", 3, true)),
                at,
                UUID.randomUUID());
    }

    private static CatalogChange event(Instant at) {
        return new CatalogChange.EventChanged(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Konser",
                T0,
                T0.plusSeconds(3600),
                CatalogStatus.PUBLISHED,
                1,
                at,
                UUID.randomUUID());
    }

    private static SaleChange sale(Instant at) {
        return new SaleChange(
                UUID.randomUUID(),
                UUID.randomUUID(),
                AllocationKind.QUANTITY,
                UUID.randomUUID(),
                null,
                List.of(new SaleChange.SoldSection("FLOOR", 2)),
                null,
                null,
                at,
                UUID.randomUUID());
    }

    private static MembershipChange membership(Instant at) {
        return new MembershipChange(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                MembershipState.ACTIVE,
                T0,
                false,
                at,
                1,
                UUID.randomUUID());
    }

    private static MembershipFee fee(Instant at) {
        return new MembershipFee(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                BigDecimal.TEN,
                "TRY",
                at,
                UUID.randomUUID());
    }

    static final class RecordingWriter implements ReadModelWriter {

        final List<String> calls = new ArrayList<>();
        boolean failing;

        @Override
        public void bookings(List<BookingChange> changes) {
            calls.add("bookings " + changes.size());
        }

        @Override
        public void payments(List<PaymentChange> changes) {
            calls.add("payments " + changes.size());
        }

        @Override
        public void catalog(List<CatalogChange> changes) {
            calls.add("catalog " + changes.size());
        }

        @Override
        public void sales(List<SaleChange> changes) {
            if (failing) {
                throw new IllegalArgumentException("ClickHouse unavailable");
            }
            calls.add("sales " + changes.size());
        }

        @Override
        public void memberships(List<MembershipChange> changes) {
            calls.add("memberships " + changes.size());
        }

        @Override
        public void membershipFees(List<MembershipFee> fees) {
            calls.add("fees " + fees.size());
        }

        @Override
        public void advance(ChangeSource source, Instant latest) {
            calls.add("advance " + source + " " + latest);
        }
    }
}
