package com.reservation.saga.domain;

import java.util.UUID;

/** Saga'nın katılımcıya komutu (ADR-0076). Hepsi tekrarlanabilir: zaman aşımında aynı komut yeniden gönderilir. */
public sealed interface Command {

    /** payment: parayı al (anahtar {@link BookingSnapshot#requestKey()}). */
    record Charge(BookingSnapshot booking) implements Command {}

    /** payment: alınmış parayı geri ver. */
    record Refund(UUID paymentId) implements Command {}

    /** inventory: parası alınmış tutmayı müşteri adına sat. */
    record ConfirmSale(BookingSnapshot booking, UUID paymentId) implements Command {}

    /** booking: satıldı, rezervasyon {@code CONFIRMED}. */
    record ConfirmBooking(UUID paymentId) implements Command {}

    /** booking: para alınamadı, rezervasyon yeniden ödeme bekler. */
    record ReopenBooking(String reason) implements Command {}

    /** booking: para iade edildi, rezervasyon {@code FAILED}. */
    record FailBooking(UUID paymentId) implements Command {}
}
