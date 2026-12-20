package com.reservation.platform.logging;

import org.slf4j.Marker;
import org.slf4j.MarkerFactory;

/**
 * Log türleri (ADR-0060): satır bir SLF4J {@link Marker} taşır, Boot'un ECS biçimleyicisi onu {@code tags} dizisine yazar,
 * Collector {@code tags}'tan Loki etiketi {@code log_type}'ı türetir. Türü olmayan satır uygulama logudur.
 *
 * <ul>
 *   <li>{@link #SECURITY}: kimlik ve yetki olayları ({@link SecurityEvent}); Loki'de ayrı akış, daha uzun saklama.
 *   <li>{@link #ACCESS}: gateway'in istek başına yazdığı tek satır ({@code AccessLogFilter}).
 * </ul>
 *
 * <p>Denetim kaydı (kim neyi değiştirdi) log türü değildir: iş işlemiyle aynı transaction'da veritabanına yazılır
 * (step-14.10).
 */
public final class LogTypes {

    public static final Marker SECURITY = MarkerFactory.getMarker("security");
    public static final Marker ACCESS = MarkerFactory.getMarker("access");

    private LogTypes() {}
}
