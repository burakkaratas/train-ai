package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.SoldUnits;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Çıkış portu: parası alınan rezervasyonun satış sonucu (ADR-0074) ve satışın geri alınması (ADR-0094). booking satılanı
 * {@code CONFIRMED} yazar, payment satılamayanın parasını iade eder; geri alınanın parası iade edilir, rezervasyon
 * {@code CANCELLED} olur.
 *
 * <p>Olay outbox'tan gider (ADR-0075): çağıranın işleminde yazılır, commit'ten sonra yayınlanır.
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

    /**
     * Satış geri alındı; para iade edilmeli. Okuma modeli satılanı doluluktan düşer.
     *
     * @param units geri alınan, satışla aynı yapıda; tekrar gelen komutta satış çoktan geri alınmışsa bilinmez
     *     ({@code null}), okuma modeli ilk olayla düşmüştü
     */
    void released(
            BookingAllocation allocation,
            ProviderId provider,
            @Nullable SoldUnits units,
            UUID paymentId,
            Instant occurredAt);

    /**
     * Satış geri alınamadı; rezervasyon onaylı kalır.
     *
     * @param rejection {@code INV-BUS-0021} (etkinlik ya da aralık başlamış) ya da {@code INV-BUS-0022} (satış yok)
     */
    void releaseRejected(BookingAllocation allocation, UUID paymentId, String rejection, Instant occurredAt);
}
