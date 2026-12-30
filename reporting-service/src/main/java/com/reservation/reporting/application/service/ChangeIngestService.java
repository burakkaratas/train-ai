package com.reservation.reporting.application.service;

import com.reservation.reporting.application.port.in.ChangeIngest;
import com.reservation.reporting.application.port.out.ReadModelWriter;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.MembershipChange;
import com.reservation.reporting.domain.MembershipFee;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.SaleChange;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Service;

/**
 * Partinin değişikliklerini yazar, sonra kaynağın su seviyesini partinin en yeni olayına çeker (ADR-0082). Sıra
 * önemli: su seviyesi yazılmış veriden ileri gidemez; arada düşülürse parti yeniden gelir, su seviyesi geride kalır
 * (güvenli yön). Boş parti (hepsi okunamadı ya da tanınmadı) hiçbir şey yazmaz. Yazılan her olayın gecikmesi ölçülür
 * (ADR-0087, {@link IngestMetrics}).
 */
@Service
class ChangeIngestService implements ChangeIngest {

    private final ReadModelWriter writer;
    private final IngestMetrics metrics;

    ChangeIngestService(ReadModelWriter writer, IngestMetrics metrics) {
        this.writer = writer;
        this.metrics = metrics;
    }

    @Override
    public void bookings(List<BookingChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.bookings(changes);
        advanced(
                ChangeSource.BOOKING,
                changes.stream().map(BookingChange::occurredAt).toList());
    }

    @Override
    public void payments(List<PaymentChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.payments(changes);
        advanced(
                ChangeSource.PAYMENT,
                changes.stream().map(PaymentChange::occurredAt).toList());
    }

    @Override
    public void catalog(List<CatalogChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.catalog(changes);
        advanced(
                ChangeSource.CATALOG,
                changes.stream().map(CatalogChange::occurredAt).toList());
    }

    @Override
    public void sales(List<SaleChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.sales(changes);
        advanced(ChangeSource.SALE, changes.stream().map(SaleChange::soldAt).toList());
    }

    @Override
    public void memberships(List<MembershipChange> changes) {
        if (changes.isEmpty()) {
            return;
        }
        writer.memberships(changes);
        advanced(
                ChangeSource.MEMBERSHIP,
                changes.stream().map(MembershipChange::occurredAt).toList());
    }

    @Override
    public void membershipFees(List<MembershipFee> fees) {
        if (fees.isEmpty()) {
            return;
        }
        writer.membershipFees(fees);
        advanced(
                ChangeSource.MEMBERSHIP_PAYMENT,
                fees.stream().map(MembershipFee::occurredAt).toList());
    }

    /**
     * Su seviyesi partinin en yeni olayına çekilir; sonra gecikme ölçülür (ADR-0087): yalnızca yazılmış olaylar sayılır,
     * yazma düşerse ölçüm de yok.
     */
    private void advanced(ChangeSource source, List<Instant> moments) {
        writer.advance(source, moments.stream().max(Comparator.naturalOrder()).orElseThrow());
        metrics.written(source, moments);
    }
}
