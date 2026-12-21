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

        defaults.put("spring.kafka.producer.key-serializer", "org.apache.kafka.common.serialization.StringSerializer");
        defaults.put("spring.kafka.producer.value-serializer", "io.apicurio.registry.serde.avro.AvroKafkaSerializer");
        defaults.put("spring.kafka.producer.properties.apicurio.registry.auto-register", "true");
        defaults.put("spring.kafka.producer.properties.max.block.ms", "2000");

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
        // İstemci açılışta bütün ayarlarını INFO'da, yüz satırlık tek bir kayıtta yazar (parola alanlarının
        // adları dahil): log şemasının denetimine (ADR-0059) takılır, okuyana da gürültü. Uyarı ve hatalar kalır.
        defaults.put("logging.level.org.apache.kafka.common.config.AbstractConfig", "WARN");
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
