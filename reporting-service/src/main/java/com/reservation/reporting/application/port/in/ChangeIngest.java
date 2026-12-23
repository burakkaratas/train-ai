package com.reservation.reporting.application.port.in;

import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.PaymentChange;
import java.util.List;

/**
 * Okuma modelinin beslenmesi (ADR-0082): bir dinleyici partisinin değişiklikleri tek seferde yazılır. Yazma
 * idempotent: aynı değişiklik ikinci kez gelirse (yeniden deneme, yeniden yayın) okumada tek satırdır. Hata çağırana
 * döner; parti yeniden denenir, offset ilerlemez.
 */
public interface ChangeIngest {

    void bookings(List<BookingChange> changes);

    void payments(List<PaymentChange> changes);
}
