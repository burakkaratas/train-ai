package com.reservation.saga.domain;

/**
 * Saga'nın adımı (ADR-0076). İlk üçü sürüyor (bir yanıt bekler, son tarihi var), son üçü bitmiş.
 *
 * <pre>
 * CHARGING ──CAPTURED──▶ CONFIRMING_SALE ──SOLD──▶ CONFIRMED
 *    │                         │
 *    └─DECLINED, FAILED─▶ PAYMENT_FAILED    └─REJECTED─▶ REFUNDING ──REFUNDED──▶ FAILED
 * </pre>
 */
public enum SagaStatus {
    /** payment'a CHARGE gönderildi; sonucunu bekler. */
    CHARGING,
    /** Para alındı, inventory'ye CONFIRM_SALE gönderildi; satışı bekler. */
    CONFIRMING_SALE,
    /** Satılamadı, payment'a REFUND gönderildi; iadeyi bekler. */
    REFUNDING,
    /** Satıldı; booking'e CONFIRM gönderildi. */
    CONFIRMED,
    /** Para alınamadı; booking'e REOPEN gönderildi, müşteri yeni anahtarla yeniden öder (yeni saga). */
    PAYMENT_FAILED,
    /** Para iade edildi; booking'e FAIL gönderildi. */
    FAILED;

    /** Bir yanıt bekliyor mu. */
    public boolean isActive() {
        return this == CHARGING || this == CONFIRMING_SALE || this == REFUNDING;
    }
}
