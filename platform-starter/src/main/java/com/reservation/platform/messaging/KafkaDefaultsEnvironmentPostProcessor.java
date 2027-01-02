package com.reservation.platform.messaging;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Kafka bağlantısının varsayılanları (ADR-0072). Servis yalnızca istemci adını verir:
 *
 * <pre>{@code
 * reservation:
 *   kafka:
 *     client-id: booking
 * }</pre>
 *
 * <p>Gerisi buradan gelir:
 *
 * <ul>
 *   <li>Adres {@code localhost:9092}, kayıt servisi {@code http://localhost:8280} (docker compose).
 *   <li>Tüketici grubu ve istemci adı {@code booking}: broker'da ve Kafka'nın metriklerinde servis adıyla görünür.
 *   <li>Anahtar metin (olayın varlığının kimliği; aynı varlığın olayları aynı bölüme, sırayla), değer Avro. Serializer
 *       şemayı kayıt servisinde bulur, yoksa kaydeder; kayıt servisi uyumluluk kuralını (FULL_TRANSITIVE) uygular ve
 *       uymayan şemayı reddeder. Deserializer yazanın şemasını kayıt servisinden alır, olayı üretilen sınıfa (okuyanın
 *       şeması) çevirir.
 *   <li>Okunamayan mesaj tüketiciyi durdurmaz: {@code ErrorHandlingDeserializer} hatayı kayda koyar, hata işleyici
 *       beklemeden DLT'ye yazar ({@link ReservationKafkaAutoConfiguration}).
 *   <li>Yeni tüketici grubu topic'in başından okur ({@code earliest}): ilk dağıtımdan önce yayınlanan olay kaybolmaz.
 *   <li>Broker'a ulaşılamazsa {@code send} 2 saniyede düşer (Kafka'nın varsayılanı 60 saniye): yayın isteği bekletmez.
 *   <li><b>Üretici</b> (ADR-0073): {@code acks=all} ve idempotent üretici açıkça (Kafka 3+'ın varsayılanı; yazılı
 *       olsun: olay bir kez ve bölümdeki bütün kopyalara yazılınca onaylanır), 5 ms bekleyip partileme
 *       ({@code linger.ms}; aynı anda yayınlanan olaylar tek istekte), lz4 sıkıştırma (Avro olay 280 B, parti
 *       sıkışır; lz4 CPU'ya en ucuzu), teslim en çok {@value #DELIVERY_TIMEOUT_MILLIS} ms ({@code delivery.timeout.ms};
 *       varsayılan 120 s: yavaş broker'da gönderim iki dakika askıda kalır, devre (ADR-0072) hiç açılmazdı; broker
 *       isteği {@value #REQUEST_TIMEOUT_MILLIS} ms'de yanıtlamazsa yeniden denenir).
 *   <li><b>Tüketici</b> (ADR-0073): bir {@code poll} en çok {@value #MAX_POLL_RECORDS} kayıt (varsayılan 500; her
 *       kayıt bir e-posta, uzun parti bir kopyada yığılır), dinleyici topic'in bölüm sayısı kadar (3) thread ile
 *       ({@code ReservationTopics.PARTITIONS}; fazlası boşta durur), iki {@code poll} arası en çok {@value #MAX_POLL_INTERVAL_MILLIS} ms:
 *       en kötü parti (100 kaydın hepsi dört denemeyle, ~3,5 s bekleme + işleme) 300 s'lik varsayılanı aşar ve broker
 *       tüketiciyi gruptan atardı. Çökmüş tüketiciyi kalp atışı yakalar ({@code session.timeout.ms} 45 s, varsayılan).
 *   <li>Koddaki topic ayarı var olan topic'e de uygulanır ({@code modify-topic-configs}): Spring Kafka varsayılanda
 *       ayarı yalnızca topic'i açarken yazar.
 *   <li>İstemcinin açılıştaki ayar dökümü ({@code AbstractConfig}, INFO) yazılmaz.
 * </ul>
 *
 * <p>Kaynak <b>en düşük önceliğe</b> eklenir: servisin {@code application.yaml}'ı ve ortam değişkenleri
 * ({@code SPRING_KAFKA_BOOTSTRAP_SERVERS}, {@code SPRING_KAFKA_PROPERTIES_APICURIO_REGISTRY_URL}) her zaman üstün gelir.
 */
public final class KafkaDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationKafkaDefaults";
    static final String CLIENT_ID = "reservation.kafka.client-id";

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,62}");

    /** Üreticinin teslim üst sınırı (ms): kuyruğa girişten onaya; {@code linger.ms + request.timeout.ms}'den büyük olmalı. */
    static final int DELIVERY_TIMEOUT_MILLIS = 10_000;

    /** Broker'ın bir isteğe yanıt süresi (ms); aşınca istek yeniden denenir (teslim süresi içinde). */
    static final int REQUEST_TIMEOUT_MILLIS = 5_000;

    /** Partileme beklemesi (ms). */
    static final int LINGER_MILLIS = 5;

    /** Bir {@code poll}'un en çok kaydı. */
    static final int MAX_POLL_RECORDS = 100;

    /** İki {@code poll} arası üst sınır (ms): {@code MAX_POLL_RECORDS × (yeniden deneme toplamı + işleme)} için pay. */
    static final int MAX_POLL_INTERVAL_MILLIS = 600_000;

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String clientId = environment.getProperty(CLIENT_ID);
        if (clientId == null) {
            return;
        }
        if (!NAME.matcher(clientId).matches()) {
            throw new SystemException(PlatformErrorCodes.CONFIGURATION_INVALID, null, CLIENT_ID, clientId);
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("spring.kafka.bootstrap-servers", "localhost:9092");
        defaults.put("spring.kafka.client-id", clientId);
        defaults.put("spring.kafka.properties.apicurio.registry.url", "http://localhost:8280/apis/registry/v3");

        defaults.put("spring.kafka.admin.modify-topic-configs", "true");

        defaults.put("spring.kafka.producer.key-serializer", "org.apache.kafka.common.serialization.StringSerializer");
        defaults.put("spring.kafka.producer.value-serializer", "io.apicurio.registry.serde.avro.AvroKafkaSerializer");
        defaults.put("spring.kafka.producer.properties.apicurio.registry.auto-register", "true");
        defaults.put("spring.kafka.producer.properties.max.block.ms", "2000");
        defaults.put("spring.kafka.producer.acks", "all");
        defaults.put("spring.kafka.producer.properties.enable.idempotence", "true");
        defaults.put("spring.kafka.producer.compression-type", "lz4");
        defaults.put("spring.kafka.producer.properties.linger.ms", String.valueOf(LINGER_MILLIS));
        defaults.put("spring.kafka.producer.properties.request.timeout.ms", String.valueOf(REQUEST_TIMEOUT_MILLIS));
        defaults.put("spring.kafka.producer.properties.delivery.timeout.ms", String.valueOf(DELIVERY_TIMEOUT_MILLIS));

        defaults.put("spring.kafka.consumer.group-id", clientId);
        defaults.put("spring.kafka.consumer.auto-offset-reset", "earliest");
        defaults.put(
                "spring.kafka.consumer.key-deserializer", "org.apache.kafka.common.serialization.StringDeserializer");
        defaults.put(
                "spring.kafka.consumer.value-deserializer",
                "org.springframework.kafka.support.serializer.ErrorHandlingDeserializer");
        defaults.put(
                "spring.kafka.consumer.properties.spring.deserializer.value.delegate.class",
                "io.apicurio.registry.serde.avro.AvroKafkaDeserializer");
        defaults.put("spring.kafka.consumer.properties.apicurio.registry.use-specific-avro-reader", "true");
        defaults.put("spring.kafka.consumer.max-poll-records", String.valueOf(MAX_POLL_RECORDS));
        defaults.put("spring.kafka.consumer.properties.max.poll.interval.ms", String.valueOf(MAX_POLL_INTERVAL_MILLIS));
        defaults.put("spring.kafka.listener.concurrency", String.valueOf(ReservationTopics.PARTITIONS));
        // İstemci açılışta bütün ayarlarını INFO'da, yüz satırlık tek bir kayıtta yazar (parola alanlarının
        // adları dahil): log şemasının denetimine (ADR-0059) takılır, okuyana da gürültü. Uyarı ve hatalar kalır.
        defaults.put("logging.level.org.apache.kafka.common.config.AbstractConfig", "WARN");
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
