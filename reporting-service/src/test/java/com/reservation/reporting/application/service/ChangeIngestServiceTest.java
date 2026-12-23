package com.reservation.reporting.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.reporting.application.port.out.ReadModelWriter;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingRow;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.CatalogStatus;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.PaymentOutcome;
import com.reservation.reporting.domain.SaleChange;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Partinin yazılması (ADR-0082, ADR-0083): önce değişiklikler, sonra su seviyesi partinin en yeni anına; boş parti yazmaz. */
class ChangeIngestServiceTest {

    static final Instant T0 = Instant.parse("2026-12-23T10:00:00Z");

    final RecordingWriter writer = new RecordingWriter();
    final ChangeIngestService service = new ChangeIngestService(writer);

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

    @Test
    void anEmptyBatchWritesNothing() {
        service.bookings(List.of());
        service.payments(List.of());
        service.catalog(List.of());
        service.sales(List.of());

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

    static final class RecordingWriter implements ReadModelWriter {

        final List<String> calls = new ArrayList<>();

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
            calls.add("sales " + changes.size());
        }

        @Override
        public void advance(ChangeSource source, Instant latest) {
            calls.add("advance " + source + " " + latest);
        }
    }
}
