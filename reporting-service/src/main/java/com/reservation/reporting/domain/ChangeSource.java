package com.reservation.reporting.domain;

/**
 * Okuma modelini besleyen kaynak (ADR-0082): her kaynağın kendi su seviyesi var, raporun {@code asOf}'u kaynağınınki.
 * Ad tablodaki değer ({@code ingest_watermark.source}).
 */
public enum ChangeSource {
    BOOKING,
    PAYMENT
}
