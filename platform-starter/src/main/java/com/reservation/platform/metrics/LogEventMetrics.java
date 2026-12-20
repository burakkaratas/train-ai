package com.reservation.platform.metrics;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import org.slf4j.LoggerFactory;

/**
 * Log olaylarının sayısı (ADR-0062): {@code reservation.log.events{log.level}} sayacı. ADR-0060'ın seviye kuralı
 * ("ERROR yalnızca ele alınmamış hata") böylece Prometheus'ta ölçülür ve uyarıya bağlanır; satırın kendisi Loki'de.
 * Logback'in kök logger'ına bir appender olarak takılır: seviyesi süzgeçten geçen her olay bir kez sayılır, mesaj
 * okunmaz. Yalnızca WARN ve ERROR sayılır: INFO ve altı istek hacmiyle büyür ve zaten erişim satırı/HTTP metriği var.
 */
public final class LogEventMetrics extends AppenderBase<ILoggingEvent> implements AutoCloseable {

    public static final String INSTRUMENT = "reservation.log.events";
    static final AttributeKey<String> LOG_LEVEL = AttributeKey.stringKey("log.level");
    static final String APPENDER_NAME = "reservation-log-event-metrics";

    private final LongCounter events;

    LogEventMetrics(OpenTelemetry openTelemetry) {
        this.events = openTelemetry
                .getMeter(LogEventMetrics.class.getPackageName())
                .counterBuilder(INSTRUMENT)
                .setDescription("WARN ve ERROR log olayları")
                .setUnit("{event}")
                .build();
        setName(APPENDER_NAME);
    }

    /** Kök logger'a takar (Logback değilse hiçbir şey yapmaz, sayaç boş kalır). */
    public static LogEventMetrics attach(OpenTelemetry openTelemetry) {
        LogEventMetrics metrics = new LogEventMetrics(openTelemetry);
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            metrics.setContext(context);
            metrics.start();
            Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
            root.detachAppender(APPENDER_NAME);
            root.addAppender(metrics);
        }
        return metrics;
    }

    @Override
    protected void append(ILoggingEvent event) {
        if (event.getLevel().isGreaterOrEqual(Level.WARN)) {
            events.add(1, Attributes.of(LOG_LEVEL, event.getLevel().toString()));
        }
    }

    @Override
    public void close() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).detachAppender(this);
        }
        stop();
    }
}
