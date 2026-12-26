package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.BookingAllocation;
import java.util.UUID;

/**
 * Giriş portu: parası alınan rezervasyonun satışı (ADR-0076, orkestrasyon) ve satışın geri alınması (ADR-0094, iptal).
 * Saga'nın komutunu dinleyen adapter çağırır; sonuç {@code inventory.events}'e yazılır.
 */
public interface BookingSales {

    /** Müşterinin iptali: iade kuralı yalnızca buna bakar (sağlayıcının iptali her zaman geri alınır). */
    String CUSTOMER_REASON = "CUSTOMER";

    /**
     * Para alındı: rezervasyonun tutması satılır, sonucu yayınlanır ({@code SOLD}; satılamazsa {@code REJECTED} ve
     * inventory'nin hata kodu, para iade edilmeli). Tekrarlanabilir: satış onayı aynı satışı döner (ADR-0042), sonuç
     * yeniden yayınlanır. Redis'e ulaşılamıyor ve tutma tabloda da yoksa 500 ({@code INV-SYS-0001}): yeniden denenir.
     */
    void sell(BookingAllocation allocation, UUID paymentId);

    /**
     * İptal: satış geri alınır (slotlar boşalır, havuzun satılanı düşer, aralık açılır), sonucu yayınlanır
     * ({@code RELEASED}; para iade edilmeli). <b>İade kuralı:</b> müşterinin iptali ({@link #CUSTOMER_REASON}) etkinlik
     * ya da aralık başladıysa reddedilir ({@code RELEASE_REJECTED}, {@code INV-BUS-0021}); sağlayıcının iptali
     * ({@code EVENT_CANCELLED}, {@code RESOURCE_CLOSED}) her zaman geri alınır. Satış yoksa {@code INV-BUS-0022}.
     * Tekrarlanabilir: geri alınmış satış için {@code RELEASED} yeniden yayınlanır.
     *
     * @param reason iptalin nedeni (booking'in {@code CancellationReason} adı)
     */
    void release(BookingAllocation allocation, UUID paymentId, String reason);
}
