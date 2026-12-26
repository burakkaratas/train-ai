package com.reservation.booking.application.port.in;

import com.reservation.booking.domain.BookingId;
import java.util.UUID;

/**
 * Giriş portu: iptalin saga'dan gelen sonucu (ADR-0094). Saga'nın komutlarını dinleyen adapter çağırır. Her biri
 * tekrarlanabilir: yalnızca iptali süren ({@code CANCELLING}) rezervasyon değişir; komut ikinci kez gelirse ya da
 * rezervasyon bu serviste yoksa bir şey yapılmaz.
 */
public interface CancellationOutcomes {

    /** inventory satışı geri aldı, payment parayı iade etti: rezervasyon {@code CANCELLED}. */
    void cancelled(BookingId id, UUID paymentId);

    /**
     * inventory geri almayı reddetti (etkinlik ya da aralık başlamış): rezervasyon onaylı kalır, müşteriye söylenir.
     *
     * @param reason inventory'nin ret kodu (ör. {@code INV-BUS-0021})
     */
    void kept(BookingId id, String reason);
}
