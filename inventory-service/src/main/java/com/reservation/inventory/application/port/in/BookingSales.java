package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.BookingAllocation;
import java.util.UUID;

/**
 * Giriş portu: parası alınan rezervasyonun satışı (ADR-0076, orkestrasyon). Saga'nın komutunu dinleyen adapter çağırır;
 * sonuç {@code inventory.events}'e yazılır.
 */
public interface BookingSales {

    /**
     * Para alındı: rezervasyonun tutması satılır, sonucu yayınlanır ({@code SOLD}; satılamazsa {@code REJECTED} ve
     * inventory'nin hata kodu, para iade edilmeli). Tekrarlanabilir: satış onayı aynı satışı döner (ADR-0042), sonuç
     * yeniden yayınlanır. Redis'e ulaşılamıyor ve tutma tabloda da yoksa 500 ({@code INV-SYS-0001}): yeniden denenir.
     */
    void sell(BookingAllocation allocation, UUID paymentId);
}
