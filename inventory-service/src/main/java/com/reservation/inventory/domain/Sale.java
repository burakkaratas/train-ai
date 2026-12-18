package com.reservation.inventory.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Bir tutmanın satışı (ADR-0042): booking-service ödemeden sonra tutmayı onaylar, tutma kalıcı olur. Ayırma türü kadar
 * kayıt (ADR-0034): slot, adet, aralık. Kimliği tutmanın kimliğidir: bir tutma en çok bir kez satılır, aynı tutmanın
 * ikinci onayı aynı satışı bulur.
 *
 * <p>Fiyat onay anında sabitlenir ve satışla saklanır: etkinliğin fiyatı sonra değişse de satılanın fiyatı değişmez.
 */
public sealed interface Sale permits SlotSale, QuantitySale, RangeSale {

    HoldId holdId();

    /** Tutan ve satın alan kullanıcı (token'daki {@code sub}). */
    UUID holderId();

    Money price();

    /** Onayı yapan servis (servis token'ındaki {@code azp}, ADR-0041): ör. {@code booking-service}. */
    String soldBy();

    Instant soldAt();
}
