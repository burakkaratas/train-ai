package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.BookingAllocation;
import java.util.UUID;

/**
 * Giriş portu: parası alınan rezervasyonun satışı (ADR-0074, koreografi). booking'in ve payment'ın olaylarını dinleyen
 * adapter çağırır; sonuç {@code inventory.events}'e yazılır.
 */
public interface BookingSales {

    /** Rezervasyonun ayırmasını saklar. Tekrarlanabilir: ikinci kez gelen ayırma bir şey değiştirmez. */
    void allocated(BookingAllocation allocation);

    /**
     * Para alındı: rezervasyonun tutması satılır, sonucu yayınlanır ({@code SOLD}; satılamazsa {@code REJECTED} ve
     * inventory'nin hata kodu, para iade edilmeli). Tekrarlanabilir: satış onayı aynı satışı döner (ADR-0042), sonuç
     * yeniden yayınlanır.
     *
     * <ul>
     *   <li>Rezervasyonun ayırması bilinmiyorsa (booking'in olayı henüz gelmedi ya da kayboldu) 500
     *       ({@code INV-SYS-0002}): olay yeniden denenir, denemeler biterse DLT'ye; booking'in süre aşımı işi satışı
     *       HTTP ile yapar.
     *   <li>Redis'e ulaşılamıyor ve tutma tabloda da yoksa 500 ({@code INV-SYS-0001}): yeniden denenir.
     * </ul>
     */
    void paid(UUID bookingId, UUID paymentId);
}
