package com.reservation.saga.domain;

import java.util.UUID;

/** Katılımcının yanıtı: payment'ın ve inventory'nin olayları, saga'nın diliyle (ADR-0076). */
public sealed interface Reply {

    /** Para alındı. */
    record Captured(UUID paymentId) implements Reply {}

    /** Sağlayıcı reddetti; {@code reason} müşteriye gider (ör. INSUFFICIENT_FUNDS). */
    record Declined(String reason) implements Reply {}

    /** Sağlayıcıya ulaşılamadı, ödeme kapandı. */
    record PaymentFailed() implements Reply {}

    /** Para iade edildi. */
    record Refunded(UUID paymentId) implements Reply {}

    /** Tutma satıldı. */
    record Sold(UUID paymentId) implements Reply {}

    /** Tutma satılamadı (süresi doldu, bırakıldı); para iade edilmeli. */
    record Rejected(UUID paymentId) implements Reply {}
}
