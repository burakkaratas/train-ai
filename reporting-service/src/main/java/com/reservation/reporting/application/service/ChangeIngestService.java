package com.reservation.reporting.application.service;

import com.reservation.reporting.application.port.in.ChangeIngest;
import com.reservation.reporting.application.port.out.ReadModelWriter;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.SaleChange;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Partinin değişikliklerini yazar, sonra kaynağın su seviyesini partinin en yeni olayına çeker (ADR-0082). Sıra
 * önemli: su seviyesi yazılmış veriden ileri gidemez; arada düşülürse parti yeniden gelir, su seviyesi geride kalır
 * (güvenli yön). Boş parti (hepsi okunamadı ya da tanınmadı) hiçbir şey yazmaz.
 */
@Service
class ChangeIngestService implements ChangeIngest {

    private final ReadModelWriter writer;

    ChangeIngestService(ReadModelWriter writer) {
        this.writer = writer;
    }

    @Override
    public void bookings(List<BookingChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.bookings(changes);
        writer.advance(
                ChangeSource.BOOKING,
                latest(changes.stream().map(BookingChange::occurredAt).toList()));
    }

    @Override
    public void payments(List<PaymentChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.payments(changes);
        writer.advance(
                ChangeSource.PAYMENT,
                latest(changes.stream().map(PaymentChange::occurredAt).toList()));
    }

    @Override
    public void catalog(List<CatalogChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.catalog(changes);
        writer.advance(
                ChangeSource.CATALOG,
                latest(changes.stream().map(CatalogChange::occurredAt).toList()));
    }

    @Override
    public void sales(List<SaleChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.sales(changes);
        writer.advance(
                ChangeSource.SALE,
                latest(changes.stream().map(SaleChange::soldAt).toList()));
    }

    private static Instant latest(List<Instant> moments) {
        return moments.stream().max(Comparator.naturalOrder()).orElseThrow();
    }
}
