package com.reservation.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKafka;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

/**
 * Tüketici grubunun geriliği (ADR-0087), gerçek Kafka'yla: grubun commit ettiği offset ile bölümün sonu arasındaki fark
 * konu başına toplanır; Kafka'ya ulaşılamazsa nokta yazılmaz (sıfır değil).
 */
class KafkaConsumerLagIT {

    private static Admin admin(String bootstrap) {
        return Admin.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 2000,
                AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 3000));
    }

    @Test
    void theLagIsTheUnreadMessagesSummedOverThePartitions() throws Exception {
        String topic = "lag-" + UUID.randomUUID();
        String group = "group-" + UUID.randomUUID();
        try (Admin admin = admin(ReservationKafka.bootstrapServers())) {
            admin.createTopics(List.of(new NewTopic(topic, 2, (short) 1))).all().get();
            produce(topic, 0, 4);
            produce(topic, 1, 3);
            commit(admin, group, Map.of(new TopicPartition(topic, 0), 1L, new TopicPartition(topic, 1), 3L));

            InMemoryMetricReader reader = InMemoryMetricReader.create();
            try (KafkaConsumerLag lag = KafkaConsumerLag.observe(
                    admin(ReservationKafka.bootstrapServers()), group, openTelemetry(reader))) {
                assertThat(lag.lagByTopic()).containsExactly(Map.entry(topic, 3L));

                LongPointData point = points(reader).getFirst();
                assertThat(point.getValue()).isEqualTo(3L);
                assertThat(point.getAttributes())
                        .isEqualTo(Attributes.of(KafkaConsumerLag.GROUP, group, KafkaConsumerLag.TOPIC, topic));
            }
        }
    }

    /** Hiç commit etmemiş grubun konusu görünmez. */
    @Test
    void aGroupWithoutCommitsHasNoLag() {
        try (KafkaConsumerLag lag = KafkaConsumerLag.observe(
                admin(ReservationKafka.bootstrapServers()),
                "never-" + UUID.randomUUID(),
                OpenTelemetrySdk.builder().build())) {
            assertThat(lag.lagByTopic()).isEmpty();
        }
    }

    /** Kafka'ya ulaşılamıyor: nokta yok, metrik "bilinmiyor" der. */
    @Test
    void anUnreachableClusterWritesNoPoint() {
        InMemoryMetricReader reader = InMemoryMetricReader.create();
        try (KafkaConsumerLag lag = KafkaConsumerLag.observe(admin("localhost:1"), "group", openTelemetry(reader))) {
            assertThat(lag.lagByTopic()).isEmpty();
            assertThat(points(reader)).isEmpty();
        }
    }

    private static void produce(String topic, int partition, int count) throws Exception {
        try (var producer = new KafkaProducer<String, String>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, ReservationKafka.bootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class))) {
            for (int i = 0; i < count; i++) {
                producer.send(new ProducerRecord<>(topic, partition, null, "m" + i))
                        .get();
            }
        }
    }

    private static void commit(Admin admin, String group, Map<TopicPartition, Long> offsets)
            throws InterruptedException, ExecutionException {
        Map<TopicPartition, OffsetAndMetadata> committed = new HashMap<>();
        offsets.forEach((partition, offset) -> committed.put(partition, new OffsetAndMetadata(offset)));
        admin.alterConsumerGroupOffsets(group, committed).all().get();
    }

    private static OpenTelemetrySdk openTelemetry(InMemoryMetricReader reader) {
        return OpenTelemetrySdk.builder()
                .setMeterProvider(
                        SdkMeterProvider.builder().registerMetricReader(reader).build())
                .build();
    }

    private static List<LongPointData> points(InMemoryMetricReader reader) {
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(KafkaConsumerLag.LAG))
                .map(MetricData::getLongGaugeData)
                .flatMap(data -> data.getPoints().stream())
                .toList();
    }
}
