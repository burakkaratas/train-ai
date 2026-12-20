package com.reservation.platform.logging;

import org.slf4j.spi.LoggingEventBuilder;

/**
 * Adlandırılmış olay (ADR-0060): satıra {@code event.action} ve {@code event.outcome} alanlarını ekler. Mesaj sabit
 * kalır; sorgulanacak veri (kimlikler, adetler) {@code addKeyValue} ile ayrı alana yazılır.
 *
 * <pre>{@code
 * LogEvents.event(LOG.atInfo(), "booking.confirm", EventOutcome.SUCCESS)
 *         .addKeyValue("booking.id", id)
 *         .log("Booking confirmed");
 * }</pre>
 *
 * <p>İş olayının adı küçük harfli ve noktalı: {@code <varlık>.<eylem>} ({@code hold.purge}, {@code payment.charge}).
 * OpenTelemetry'nin olay adı biçimiyle aynı; ileride {@code event.name}'e geçiş yalnızca ad değişikliğidir. Güvenlik
 * olayları için {@link SecurityEvent}.
 */
public final class LogEvents {

    private LogEvents() {}

    public static LoggingEventBuilder event(LoggingEventBuilder line, String action, EventOutcome outcome) {
        return line.addKeyValue(LogFields.EVENT_ACTION, action).addKeyValue(LogFields.EVENT_OUTCOME, outcome.value());
    }
}
