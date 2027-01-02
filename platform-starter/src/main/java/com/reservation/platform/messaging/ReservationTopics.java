package com.reservation.platform.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Topic tanımları (ADR-0072). Broker topic'i kendiliğinden açmaz ({@code auto.create.topics.enable=false}): yanlış
 * yazılmış bir ad sessizce yeni topic olmaz. Üretici topic'ini, tüketici DLT'sini {@code NewTopic} bean'i olarak verir;
 * Spring Kafka'nın {@code KafkaAdmin}'i açılışta yoksa açar.
 */
public final class ReservationTopics {

    /** Ölçeklenme payı: bir tüketici grubunda en çok bu kadar kopya paralel okur. */
    static final int PARTITIONS = 3;

    /** Sıkıştırmanın en geç başlayacağı süre (ms): 7 gün. */
    static final String MAX_COMPACTION_LAG_MILLIS = "604800000";

    private static final String DEAD_LETTER_SUFFIX = ".DLT";

    private ReservationTopics() {}

    /** Olay topic'i. Kopya sayısı broker'ın varsayılanı (yerelde 1, üretimde 3). */
    public static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(PARTITIONS).build();
    }

    /**
     * Sıkıştırılmış olay topic'i ({@code cleanup.policy=compact}, ADR-0101): Kafka her anahtarın son mesajını süresiz tutar.
     * Yalnızca varlığın tam durumunu taşıyan olaylar için; silinmesi gereken kişisel veri yazılmaz.
     *
     * <p>Silinen varlığın anahtarına boş değer (tombstone) yazılır. Kafka varsayılan ayarla ancak topic'in yarısı eskiyince
     * sıkıştırır; az yazılan topic'te silinen kayıt yıllarca kalabilirdi. {@code max.compaction.lag.ms} buna sınır koyar.
     */
    public static NewTopic compacted(String name) {
        return TopicBuilder.name(name)
                .partitions(PARTITIONS)
                .compact()
                .config(TopicConfig.MAX_COMPACTION_LAG_MS_CONFIG, MAX_COMPACTION_LAG_MILLIS)
                .build();
    }

    /** Tüketicinin DLT'si: {@code <topic>.DLT}, tek bölüm (az ve elle incelenen mesaj). */
    public static NewTopic deadLetter(String topic) {
        return TopicBuilder.name(deadLetterOf(topic)).partitions(1).build();
    }

    static String deadLetterOf(String topic) {
        return topic + DEAD_LETTER_SUFFIX;
    }
}
