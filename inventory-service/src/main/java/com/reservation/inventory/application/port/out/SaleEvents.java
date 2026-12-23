package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.SoldUnits;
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

    /**
     * Satıldı: booking onaylar; okuma modeli satılanı doluluğa yazar (ADR-0083).
     *
     * @param provider etkinliğin ya da kaynağın sahibi
     * @param units satılan: bölüm başına slot, adet ya da aralık
     */
    void sold(BookingAllocation allocation, ProviderId provider, SoldUnits units, UUID paymentId, Instant occurredAt);

    /**
     * Satılamadı; para iade edilmeli.
     *
     * @param rejection inventory'nin hata kodu, ör. {@code INV-BUS-0012} (tutma yok ya da süresi doldu)
     */
    void rejected(BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt);
}
