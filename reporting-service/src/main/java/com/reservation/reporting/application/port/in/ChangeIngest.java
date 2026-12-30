package com.reservation.reporting.application.port.in;

import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.MembershipChange;
import com.reservation.reporting.domain.MembershipFee;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.SaleChange;
import java.util.List;

/**
 * Okuma modelinin beslenmesi (ADR-0082): bir dinleyici partisinin değişiklikleri tek seferde yazılır. Yazma
 * idempotent: aynı değişiklik ikinci kez gelirse (yeniden deneme, yeniden yayın) okumada tek satırdır. Hata çağırana
 * döner; parti yeniden denenir, offset ilerlemez.
 */
public interface ChangeIngest {

    void bookings(List<BookingChange> changes);

    void payments(List<PaymentChange> changes);

    /** Kataloğun değişiklikleri (ADR-0083). */
    void catalog(List<CatalogChange> changes);

    /** Satışlar (ADR-0083). */
    void sales(List<SaleChange> changes);

    /** Üyeliklerin yeni hâlleri (ADR-0107). */
    void memberships(List<MembershipChange> changes);

    /** Alınan üyelik ücretleri (ADR-0107). */
    void membershipFees(List<MembershipFee> fees);
}
