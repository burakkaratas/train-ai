package com.reservation.platform.test;

import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Testler için gerçek bir Kafka ve Apicurio Registry (Testcontainers), yereldekiyle aynı imajlar ve aynı uyumluluk
 * kuralıyla (FULL_TRANSITIVE, ADR-0072). Kayıt servisi testte bellekte tutar (yerelde PostgreSQL).
 *
 * <p>Servis testlerinin bunu çağırması gerekmez: {@code reservation.kafka.client-id} ayarlı her Spring Boot testine
 * {@link ReservationKafkaContextCustomizerFactory} kendiliğinden bağlar.
 *
 * <p>Container'lar JVM başına bir kez ve ilk kullanımda başlar (holder idiom); testler bitince Ryuk siler.
 */
public final class ReservationKafka {

    /** infra/compose.yaml'daki imajlarla aynı tutulmalı. */
    public static final String KAFKA_IMAGE = "apache/kafka:4.4.0";

    public static final String REGISTRY_IMAGE = "apicurio/apicurio-registry:3.4.1";

    static final int REGISTRY_PORT = 8080;

    /** Quarkus'un yönetim portu: sağlık burada. */
    static final int REGISTRY_MANAGEMENT_PORT = 9000;

    private ReservationKafka() {}

    private static final class Holder {
        private static final KafkaContainer KAFKA = startKafka();
        private static final GenericContainer<?> REGISTRY = startRegistry();

        private static KafkaContainer startKafka() {
            // try-with-resources değil: container test JVM'i boyunca açık kalmalı, Ryuk kapatır.
            @SuppressWarnings("resource")
            var container = new KafkaContainer(KAFKA_IMAGE).withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
            container.start();
            return container;
        }

        private static GenericContainer<?> startRegistry() {
            @SuppressWarnings("resource")
            GenericContainer<?> container = new GenericContainer<>(REGISTRY_IMAGE)
                    .withExposedPorts(REGISTRY_PORT, REGISTRY_MANAGEMENT_PORT)
                    .withEnv("APICURIO_RULES_GLOBAL_COMPATIBILITY", "FULL_TRANSITIVE")
                    .waitingFor(Wait.forHttp("/health/ready").forPort(REGISTRY_MANAGEMENT_PORT));
            container.start();
            return container;
        }
    }

    public static String bootstrapServers() {
        return Holder.KAFKA.getBootstrapServers();
    }

    /**
     * Broker'ı dondurur (ADR-0075): bağlantılar açık kalır ama yanıt gelmez, üretici zaman aşımına düşer. Ağın koptuğu
     * ya da broker'ın asılı kaldığı durum; kapalı porttan farklı olarak istemci hemen hata almaz.
     */
    public static void pause() {
        DockerClientFactory.instance()
                .client()
                .pauseContainerCmd(Holder.KAFKA.getContainerId())
                .exec();
    }

    /** Dondurulan broker'ı sürdürür. */
    public static void unpause() {
        DockerClientFactory.instance()
                .client()
                .unpauseContainerCmd(Holder.KAFKA.getContainerId())
                .exec();
    }

    /** Kayıt servisinin v3 API'si: serializer ve deserializer bu adresle konuşur. */
    public static String registryUrl() {
        return "http://" + Holder.REGISTRY.getHost() + ":" + Holder.REGISTRY.getMappedPort(REGISTRY_PORT)
                + "/apis/registry/v3";
    }
}
