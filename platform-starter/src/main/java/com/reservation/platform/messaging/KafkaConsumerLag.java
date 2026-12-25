package com.reservation.platform.messaging;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.ObservableLongGauge;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tüketici grubunun geriliği (ADR-0087): {@code reservation.kafka.consumer.lag{messaging.consumer.group.name,
 * messaging.destination.name}}, konu başına bölümlerin toplamı (bölümün son offset'i − grubun commit ettiği offset).
 * Gözlemlenen ölçer: değer her toplamada Kafka'nın yönetim API'sinden okunur ({@link Admin}); tüketicinin kendi
 * {@code records-lag} metriği yalnızca tüketici çekerken güncellenir, takılan tüketicide eski değerde kalırdı.
 *
 * <p>Grubun commit etmediği konu görünmez (henüz hiç okumamış grup). Kafka'ya {@value #TIMEOUT_SECONDS} saniyede
 * ulaşılamazsa o turda nokta yazılmaz: metrik "bilinmiyor" der, sıfır demez. Kimlik taşımaz: grup ve konu adları
 * sınırlı bir kümedir (ADR-0062).
 */
public final class KafkaConsumerLag implements AutoCloseable {

    public static final String LAG = "reservation.kafka.consumer.lag";
    static final AttributeKey<String> GROUP = AttributeKey.stringKey("messaging.consumer.group.name");
    static final AttributeKey<String> TOPIC = AttributeKey.stringKey("messaging.destination.name");
    static final long TIMEOUT_SECONDS = 5;

    private static final Logger LOG = LoggerFactory.getLogger(KafkaConsumerLag.class);

    private final Admin admin;
    private final String consumerGroup;
    private final ObservableLongGauge gauge;

    private KafkaConsumerLag(Admin admin, String group, OpenTelemetry openTelemetry) {
        this.admin = admin;
        this.consumerGroup = group;
        this.gauge = openTelemetry
                .getMeter(KafkaConsumerLag.class.getPackageName())
                .gaugeBuilder(LAG)
                .ofLongs()
                .setDescription("Tüketici grubunun geriliği: konunun okunmamış mesajları")
                .setUnit("{message}")
                .buildWithCallback(measurement -> lagByTopic()
                        .forEach((topic, lag) ->
                                measurement.record(lag, Attributes.of(GROUP, consumerGroup, TOPIC, topic))));
    }

    /** Ölçeri bağlar; {@link #close()} ölçeri kaldırır ve yönetim istemcisini kapatır. */
    public static KafkaConsumerLag observe(Admin admin, String group, OpenTelemetry openTelemetry) {
        return new KafkaConsumerLag(admin, group, openTelemetry);
    }

    /** Konu başına gerilik, ada göre sıralı; Kafka'ya ulaşılamazsa boş. */
    Map<String, Long> lagByTopic() {
        try {
            Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(consumerGroup)
                    .partitionsToOffsetAndMetadata()
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            Map<TopicPartition, OffsetSpec> latest = new LinkedHashMap<>();
            committed.forEach((partition, offset) -> {
                if (offset != null) {
                    latest.put(partition, OffsetSpec.latest());
                }
            });
            if (latest.isEmpty()) {
                return Map.of();
            }
            Map<TopicPartition, ListOffsetsResultInfo> ends =
                    admin.listOffsets(latest).all().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            Map<String, Long> lag = new TreeMap<>();
            // Kafka, işlenmiş konumu olmayan bölümü null değerle döndürebilir; türde görünmez.
            committed.forEach((partition, offset) -> {
                ListOffsetsResultInfo end = ends.get(partition);
                if (offset != null && end != null) {
                    lag.merge(partition.topic(), Math.max(0, end.offset() - offset.offset()), Long::sum);
                }
            });
            return Collections.unmodifiableMap(lag);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Map.of();
        } catch (ExecutionException | TimeoutException unreachable) {
            LOG.atDebug()
                    .setCause(unreachable)
                    .addKeyValue("messaging.consumer.group.name", consumerGroup)
                    .log("Consumer lag could not be read");
            return Map.of();
        }
    }

    @Override
    public void close() {
        gauge.close();
        admin.close(Duration.ofSeconds(1));
    }
}
