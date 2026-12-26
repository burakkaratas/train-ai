package com.reservation.saga.domain;

import java.util.UUID;

/**
 * Saga'nın katılımcıya komutu (ADR-0076, iptal ADR-0094). Hepsi tekrarlanabilir: zaman aşımında aynı komut yeniden
 * gönderilir.
 */
public sealed interface Command {

    /** payment: parayı al (anahtar {@link BookingSnapshot#requestKey()}). */
    record Charge(BookingSnapshot booking) implements Command {}

    /** payment: alınmış parayı geri ver (satılamadı ya da iptal edildi). */
    record Refund(UUID paymentId) implements Command {}

    /** inventory: parası alınmış tutmayı müşteri adına sat. */
    record ConfirmSale(BookingSnapshot booking, UUID paymentId) implements Command {}

    /**
     * inventory: satışı geri al (ADR-0094). {@code reason} iptalin nedeni: inventory'nin iade kuralı ona bakar
     * (müşterinin iptali başlamış etkinlikte reddedilir).
     */
    record ReleaseSale(BookingSnapshot booking, UUID paymentId, String reason) implements Command {}

    /** booking: satıldı, rezervasyon {@code CONFIRMED}. */
    record ConfirmBooking(UUID paymentId) implements Command {}

    /** booking: para alınamadı, rezervasyon yeniden ödeme bekler. */
    record ReopenBooking(String reason) implements Command {}

    /** booking: para iade edildi, rezervasyon {@code FAILED}. */
    record FailBooking(UUID paymentId) implements Command {}

    /** booking: satış geri alındı ve para iade edildi, rezervasyon {@code CANCELLED}. */
    record CancelBooking(UUID paymentId) implements Command {}

    /** booking: geri alma reddedildi, rezervasyon onaylı kalır; {@code reason} inventory'nin ret kodu. */
    record KeepBooking(String reason) implements Command {}
}
