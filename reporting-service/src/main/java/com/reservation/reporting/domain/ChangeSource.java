package com.reservation.reporting.domain;

/**
 * Okuma modelini besleyen kaynak (ADR-0082, ADR-0083): her kaynağın kendi su seviyesi var, raporun {@code asOf}'u kaynağınınki.
 * Ad tablodaki değer ({@code ingest_watermark.source}).
 */
public enum ChangeSource {
    BOOKING,
    PAYMENT,
    /** inventory'nin katalogu (ADR-0083). */
    CATALOG,
    /** inventory'nin satışları (ADR-0083). */
    SALE,
    /** Üyeliklerin son hâli (ADR-0107). */
    MEMBERSHIP,
    /** Alınan üyelik ücretleri (ADR-0107). */
    MEMBERSHIP_PAYMENT
}
