package com.reservation.reporting.domain;

/** Ödemenin sonucu (ADR-0074): para alındı, sağlayıcı reddetti, sağlayıcıya ulaşılamadı, para iade edildi. */
public enum PaymentOutcome {
    CAPTURED,
    DECLINED,
    FAILED,
    REFUNDED
}
