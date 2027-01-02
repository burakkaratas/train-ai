package com.reservation.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class KafkaDefaultsEnvironmentPostProcessorTest {

    private final KafkaDefaultsEnvironmentPostProcessor postProcessor = new KafkaDefaultsEnvironmentPostProcessor();

    private static StandardEnvironment withClientId(String clientId) {
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "application", Map.of(KafkaDefaultsEnvironmentPostProcessor.CLIENT_ID, clientId)));
        return environment;
    }

    /** İstemci adı broker'da, tüketici grubunda ve Kafka'nın metriklerinde servisin adı. */
    @Test
    void clientIdGivesTheConnectionAndTheGroup() {
        var environment = withClientId("booking");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.kafka.bootstrap-servers")).isEqualTo("localhost:9092");
        assertThat(environment.getProperty("spring.kafka.client-id")).isEqualTo("booking");
        assertThat(environment.getProperty("spring.kafka.consumer.group-id")).isEqualTo("booking");
        assertThat(environment.getProperty("spring.kafka.consumer.auto-offset-reset"))
                .isEqualTo("earliest");
        assertThat(environment.getProperty("spring.kafka.properties.apicurio.registry.url"))
                .isEqualTo("http://localhost:8280/apis/registry/v3");
    }

    /** Koddaki topic ayarı, önceden açılmış topic'e de uygulanır (ADR-0109). */
    @Test
    void topicSettingsReachExistingTopics() {
        var environment = withClientId("membership");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.kafka.admin.modify-topic-configs"))
                .isEqualTo("true");
    }

    /** Değer Avro; okunamayan mesaj tüketiciyi durdurmaz, hatası kayda konur (ADR-0072). */
    @Test
    void valuesAreAvroAndBrokenMessagesDoNotStopTheConsumer() {
        var environment = withClientId("notification");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.kafka.producer.value-serializer"))
                .isEqualTo("io.apicurio.registry.serde.avro.AvroKafkaSerializer");
        assertThat(environment.getProperty("spring.kafka.consumer.value-deserializer"))
                .isEqualTo("org.springframework.kafka.support.serializer.ErrorHandlingDeserializer");
        assertThat(environment.getProperty("spring.kafka.consumer.properties.spring.deserializer.value.delegate.class"))
                .isEqualTo("io.apicurio.registry.serde.avro.AvroKafkaDeserializer");
        assertThat(environment.getProperty(
                        "spring.kafka.consumer.properties.apicurio.registry.use-specific-avro-reader"))
                .isEqualTo("true");
    }

    /** Broker'a ulaşılamazsa yayın 60 saniye değil 2 saniye bekler. */
    @Test
    void sendDoesNotWaitAMinuteForAMissingBroker() {
        var environment = withClientId("booking");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.kafka.producer.properties.max.block.ms"))
                .isEqualTo("2000");
    }

    /** Üretici (ADR-0073): bir kez ve bütün kopyalara, partili ve sıkıştırılmış, teslim 10 saniyede biter ya da düşer. */
    @Test
    void producerWritesOnceToAllReplicasAndGivesUpInTenSeconds() {
        var environment = withClientId("booking");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.kafka.producer.acks")).isEqualTo("all");
        assertThat(environment.getProperty("spring.kafka.producer.properties.enable.idempotence"))
                .isEqualTo("true");
        assertThat(environment.getProperty("spring.kafka.producer.compression-type"))
                .isEqualTo("lz4");
        assertThat(environment.getProperty("spring.kafka.producer.properties.linger.ms"))
                .isEqualTo("5");
        assertThat(environment.getProperty("spring.kafka.producer.properties.request.timeout.ms"))
                .isEqualTo("5000");
        assertThat(environment.getProperty("spring.kafka.producer.properties.delivery.timeout.ms"))
                .isEqualTo("10000");
        // Kafka'nın kuralı: teslim süresi bekleme + istek süresinden küçükse üretici açılmaz.
        assertThat(KafkaDefaultsEnvironmentPostProcessor.DELIVERY_TIMEOUT_MILLIS)
                .isGreaterThanOrEqualTo(KafkaDefaultsEnvironmentPostProcessor.LINGER_MILLIS
                        + KafkaDefaultsEnvironmentPostProcessor.REQUEST_TIMEOUT_MILLIS);
    }

    /** Tüketici (ADR-0073): kısa parti, bölüm sayısı kadar thread, en kötü partiye yetecek poll aralığı. */
    @Test
    void consumerPollsShortBatchesWithOneThreadPerPartition() {
        var environment = withClientId("notification");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.kafka.consumer.max-poll-records"))
                .isEqualTo("100");
        assertThat(environment.getProperty("spring.kafka.consumer.properties.max.poll.interval.ms"))
                .isEqualTo("600000");
        assertThat(environment.getProperty("spring.kafka.listener.concurrency"))
                .isEqualTo(String.valueOf(ReservationTopics.PARTITIONS));
        // 100 kaydın hepsi düşse: dört deneme, 0,5 + 1 + 2 s bekleme ve işleme payı; aralık bunu aşmalı.
        // Bekleme toplamı: ilk bekleme × (1 + 2 + 4); işleme payı kayıt başına 0,5 s.
        long backOffMillis = 500L * (1 + 2 + 4);
        long worstBatchMillis = KafkaDefaultsEnvironmentPostProcessor.MAX_POLL_RECORDS * (backOffMillis + 500L);
        assertThat((long) KafkaDefaultsEnvironmentPostProcessor.MAX_POLL_INTERVAL_MILLIS)
                .isGreaterThan(worstBatchMillis);
    }

    /** İstemcinin ayar dökümü parola alanlarının adlarını taşır; log şeması onu hassas sayar (ADR-0059). */
    @Test
    void theClientConfigurationDumpIsNotLogged() {
        var environment = withClientId("booking");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("logging.level.org.apache.kafka.common.config.AbstractConfig"))
                .isEqualTo("WARN");
    }

    /** Ortam değişkeni (SPRING_KAFKA_BOOTSTRAP_SERVERS) her zaman üstün gelir. */
    @Test
    void explicitSettingsWin() {
        var environment = withClientId("booking");
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "systemEnvironment", Map.of("spring.kafka.bootstrap-servers", "kafka:19092")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.kafka.bootstrap-servers")).isEqualTo("kafka:19092");
        assertThat(environment.getPropertySources().stream().reduce((first, second) -> second))
                .get()
                .extracting(source -> source.getName())
                .isEqualTo(KafkaDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME);
    }

    /** Kafka kullanmayan servis (inventory, gateway): hiçbir şey eklenmez. */
    @Test
    void withoutClientIdNothingIsAdded() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment
                        .getPropertySources()
                        .contains(KafkaDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
    }

    /** İstemci adı tüketici grubunun ve metrik etiketinin adı; boşluklu, büyük harfli ad uygulamayı açmaz. */
    @Test
    void invalidClientIdStopsTheApplication() {
        var environment = withClientId("Booking Service");

        assertThatThrownBy(() -> postProcessor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOfSatisfying(
                        SystemException.class,
                        exception -> assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID));
    }
}
