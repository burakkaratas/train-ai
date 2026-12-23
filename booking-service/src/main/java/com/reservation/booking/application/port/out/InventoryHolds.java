package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import java.util.UUID;

/** Çıkış portu: inventory-service'teki tutmalar (ADR-0046). */
public interface InventoryHolds {

    /**
     * Tutmanın teklifi: tutan, fiyat, bitiş. Tutma yok, süresi doldu, satıldı ya da {@code holderId}'nin değilse 404
     * ({@code BKG-BUS-0001}); etkinlik satışta değilse 409 ({@code BKG-BUS-0002}). inventory'nin başka bir hatası ya da
     * ulaşılamaması çağırana kalır (502).
     */
    HoldQuote quote(HoldRef hold, UUID holderId);
}
