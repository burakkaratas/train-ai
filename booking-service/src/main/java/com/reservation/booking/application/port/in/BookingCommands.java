package com.reservation.booking.application.port.in;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.HoldRef;
import java.util.UUID;

/** Giriş portu: rezervasyon açma (ADR-0046). */
public interface BookingCommands {

    /**
     * Müşterinin inventory'deki tutmasına bir rezervasyon açar; fiyatı ve bitişi inventory'nin teklifinden alır.
     *
     * <ul>
     *   <li>Bu tutmanın rezervasyonu varsa ve aynı müşterinin aynı isteğiyse onu döner, inventory'ye gitmez
     *       ({@code created = false}).
     *   <li>Tutma yok, süresi doldu, satıldı ya da müşterinin değilse 404 ({@code BKG-BUS-0001}); başkasının
     *       rezervasyonu olan tutma da öyle.
     *   <li>Etkinlik satışta değilse 409 ({@code BKG-BUS-0002}).
     *   <li>inventory'ye ulaşılamazsa 502 ({@code PLT-API-0001}); başka bir hatası 502 ({@code PLT-API-0002}).
     * </ul>
     */
    Placement place(HoldRef hold, UUID customerId);

    /**
     * Açılan ya da bulunan rezervasyon.
     *
     * @param created {@code false}: rezervasyon önceki bir istekle açılmıştı
     */
    record Placement(Booking booking, boolean created) {}
}
