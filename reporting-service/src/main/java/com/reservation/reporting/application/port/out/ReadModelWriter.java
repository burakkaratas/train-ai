package com.reservation.reporting.application.port.out;

import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.MembershipChange;
import com.reservation.reporting.domain.MembershipFee;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.SaleChange;
import java.time.Instant;
import java.util.List;

/**
 * Okuma modelinin yazarı (ADR-0082): her çağrı tablo başına bir toplu yazma. Yalnızca ekler; son durumu ve tekrarı
 * tablonun motoru çözer (ReplacingMergeTree).
 */
public interface ReadModelWriter {

    /** Rezervasyonların son durumu ve huninin satırları. */
    void bookings(List<BookingChange> changes);

    /** Ödemelerin sonuçları. */
    void payments(List<PaymentChange> changes);

    /** Kaynakların bölümleri ve etkinliklerin son halleri (ADR-0083). */
    void catalog(List<CatalogChange> changes);

    /** Satılanlar: slot ve adette bölüm başına, aralıkta bir satır (ADR-0083). */
    void sales(List<SaleChange> changes);

    /** Üyeliklerin son hâli (ADR-0107). */
    void memberships(List<MembershipChange> changes);

    /** Alınan üyelik ücretleri (ADR-0107). */
    void membershipFees(List<MembershipFee> fees);

    /** Kaynağın su seviyesi: okuma modeline yazılmış en yeni olayın anı. */
    void advance(ChangeSource source, Instant latest);
}
