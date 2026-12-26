package com.reservation.booking.domain;

/**
 * Onaylı rezervasyon neden iptal edildi (ADR-0094). Nedeni inventory'nin iade kuralı okur: müşterinin iptali başlamış
 * bir etkinlikte ya da aralıkta reddedilir, sağlayıcının iptali her zaman iade eder. Bildirimin metni de nedene göre.
 */
public enum CancellationReason {
    /** Müşteri kendi ucundan iptal etti. */
    CUSTOMER,
    /** Sağlayıcı etkinliği iptal etti (inventory'nin katalog olayı). */
    EVENT_CANCELLED,
    /** Sağlayıcı kaynağı kapattı (inventory'nin katalog olayı); aralık rezervasyonları. */
    RESOURCE_CLOSED
}
