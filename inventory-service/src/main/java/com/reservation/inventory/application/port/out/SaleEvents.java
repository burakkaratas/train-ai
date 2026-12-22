package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.BookingAllocation;
import java.time.Instant;
import java.util.UUID;

/**
 * Çıkış portu: parası alınan rezervasyonun satış sonucu (ADR-0074). booking satılanı {@code CONFIRMED} yazar, payment
 * satılamayanın parasını iade eder.
 *
 * <p><b>Olay kaybolabilir</b> (yayın beklenmez, hata loglanır): booking'in süre aşımı işi satışı HTTP ile tekrarlar
 * (onay tekrarlanabilir); kalıcı çözüm outbox (step-10).
 */
public interface SaleEvents {

    void sold(BookingAllocation allocation, UUID paymentId, Instant occurredAt);

    /**
     * Satılamadı; para iade edilmeli.
     *
     * @param rejection inventory'nin hata kodu, ör. {@code INV-BUS-0012} (tutma yok ya da süresi doldu)
     */
    void rejected(BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt);
}
