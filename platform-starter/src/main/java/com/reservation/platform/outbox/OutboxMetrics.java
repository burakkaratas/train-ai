package com.reservation.platform.outbox;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.metrics.ObservableDoubleGauge;
import io.opentelemetry.api.metrics.ObservableLongGauge;
import java.sql.ResultSet;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Outbox'ın metrikleri (ADR-0075): gönderilen ve kenara konan olaylar, bekleyen sayısı ve en eski bekleyenin yaşı.
 * Yaş yayının gecikmesidir: Kafka kapalıyken büyür, açılınca sıfıra iner. Bekleyenler okunurken sorgu kısmi indeksle
 * çalışır; veritabanına ulaşılamazsa o okumada değer yazılmaz.
 */
final class OutboxMetrics implements DisposableBean {

    static final String EVENTS = "reservation.outbox.events";
    static final String PENDING = "reservation.outbox.pending";
    static final String AGE = "reservation.outbox.oldest.age";
    static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("outbox.outcome");

    private static final Logger LOG = LoggerFactory.getLogger(OutboxMetrics.class);
    private static final Attributes SENT = Attributes.of(OUTCOME, "sent");
    private static final Attributes FAILED = Attributes.of(OUTCOME, "failed");

    private final LongCounter eventCounter;
    private final ObservableLongGauge pendingGauge;
    private final ObservableDoubleGauge ageGauge;

    OutboxMetrics(OpenTelemetry openTelemetry, JdbcClient jdbc) {
        Meter meter = openTelemetry.getMeter(OutboxMetrics.class.getPackageName());
        eventCounter = meter.counterBuilder(EVENTS)
                .setDescription("Outbox'tan çıkan olaylar: gönderilen ve kenara konan")
                .setUnit("{event}")
                .build();
        pendingGauge = meter.gaugeBuilder(PENDING)
                .ofLongs()
                .setDescription("Gönderilmeyi bekleyen olaylar")
                .setUnit("{event}")
                .buildWithCallback(measurement -> {
                    Backlog backlog = backlog(jdbc);
                    if (backlog != null) {
                        measurement.record(backlog.count());
                    }
                });
        ageGauge = meter.gaugeBuilder(AGE)
                .setDescription("En eski bekleyen olayın yaşı; bekleyen yoksa 0")
                .setUnit("s")
                .buildWithCallback(measurement -> {
                    Backlog backlog = backlog(jdbc);
                    if (backlog != null) {
                        measurement.record(backlog.oldestAgeSeconds());
                    }
                });
    }

    void sent(int count) {
        eventCounter.add(count, SENT);
    }

    void failed() {
        eventCounter.add(1, FAILED);
    }

    private static @Nullable Backlog backlog(JdbcClient jdbc) {
        try {
            return jdbc.sql("""
                            select count(*) as pending,
                                   coalesce(extract(epoch from now() - min(created_at)), 0) as age
                              from outbox_event
                             where sent_at is null and failed_at is null""")
                    .query((ResultSet rows, int _) -> new Backlog(rows.getLong("pending"), rows.getDouble("age")))
                    .single();
        } catch (RuntimeException unreachable) {
            LOG.atDebug().setCause(unreachable).log("Outbox backlog not measured");
            return null;
        }
    }

    @Override
    public void destroy() {
        pendingGauge.close();
        ageGauge.close();
    }

    private record Backlog(long count, double oldestAgeSeconds) {}
}
