package com.reservation.saga.domain;

/**
 * Saga'nın adımı (ADR-0076, iptal ADR-0094). Süren adım bir yanıt bekler ve son tarihi vardır; bitmiş adımın yoktur.
 *
 * <pre>
 * Ödeme:  CHARGING ──CAPTURED──▶ CONFIRMING_SALE ──SOLD──▶ CONFIRMED
 *            │                         │
 *            └─DECLINED, FAILED─▶ PAYMENT_FAILED    └─REJECTED─▶ REFUNDING ──REFUNDED──▶ FAILED
 *
 * İptal:  RELEASING_SALE ──RELEASED──▶ REFUNDING_CANCELLATION ──REFUNDED──▶ CANCELLED
 *            │
 *            └─RELEASE_REJECTED─▶ CANCEL_REJECTED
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
    FAILED,
    /** İptal istendi, inventory'ye RELEASE_SALE gönderildi; satışın geri alınmasını bekler (ADR-0094). */
    RELEASING_SALE,
    /** Satış geri alındı, payment'a REFUND gönderildi; iadeyi bekler. */
    REFUNDING_CANCELLATION,
    /** Para iade edildi; booking'e CANCEL gönderildi. */
    CANCELLED,
    /** inventory geri almayı reddetti (etkinlik ya da aralık başlamış); booking'e KEEP gönderildi. */
    CANCEL_REJECTED;

    /** Bir yanıt bekliyor mu. */
    public boolean isActive() {
        return this == CHARGING
                || this == CONFIRMING_SALE
                || this == REFUNDING
                || this == RELEASING_SALE
                || this == REFUNDING_CANCELLATION;
    }
}
