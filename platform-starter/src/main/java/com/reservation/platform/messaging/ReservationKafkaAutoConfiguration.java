package com.reservation.platform.messaging;

import com.reservation.platform.resilience.ReservationCircuitBreakers;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import io.opentelemetry.api.OpenTelemetry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.LoggingProducerListener;

/**
 * Dinleyici hatası (ADR-0072): bloklayan yeniden deneme, sonra DLT.
 *
 * <ul>
 *   <li>Dinleyici hata fırlatırsa aynı mesaj üstel beklemeyle yeniden denenir ({@code reservation.kafka.retry.*});
 *       bölümün sonraki mesajları bekler, sıra bozulmaz.
 *   <li>Denemeler biterse mesaj {@code <topic>.DLT}'ye yazılır, offset ilerler; tüketici durmaz. DLT kaydının
 *       başlıklarında hata, asıl topic, bölüm ve offset var ({@code kafka_dlt-*}).
 *   <li>Okunamayan (şemaya uymayan, bozuk) mesaj yeniden denenmez: {@code DeserializationException} beklemeden DLT'ye.
 *       Değeri çözülemediği için ham baytlarıyla yazılır; çözülmüş mesajlar Avro'yla.
 * </ul>
 *
 * <p>Yeniden deneme dinleyicinin işini tekrarlar: dinleyici idempotent olmalı (tüketici olayın kimliğini saklar).
 */
@AutoConfiguration(
        after = {
            KafkaAutoConfiguration.class,
            ReservationResilienceAutoConfiguration.class,
            OpenTelemetrySdkAutoConfiguration.class
        })
@ConditionalOnClass(KafkaTemplate.class)
@ConditionalOnProperty(KafkaDefaultsEnvironmentPostProcessor.CLIENT_ID)
@EnableConfigurationProperties(KafkaMessagingProperties.class)
public class ReservationKafkaAutoConfiguration {

    /**
     * Okunamayan mesajın ham baytları için ayrı üretici: Boot'un üretici fabrikasının kopyası (aynı bağlantı, izleme),
     * değer serializer'ı bayt. Bean değil {@code KafkaTemplate}: ikinci bir şablon Boot'un şablonunu
     * ({@code @ConditionalOnMissingBean}) kapatırdı. Uygulama kapanırken üreticiyi bu sınıf kapatır.
     */
    @Bean
    RawDeadLetterProducer reservationKafkaRawDeadLetterProducer(ProducerFactory<Object, Object> producers) {
        Map<String, Object> overrides = new LinkedHashMap<>();
        overrides.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class);
        Object clientId = producers.getConfigurationProperties().get(ProducerConfig.CLIENT_ID_CONFIG);
        if (clientId != null) {
            overrides.put(ProducerConfig.CLIENT_ID_CONFIG, clientId + "-dlt");
        }
        return new RawDeadLetterProducer(producers.copyWithConfigurationOverride(overrides));
    }

    /**
     * DLT'ye yazan kurtarıcı: {@code <topic>.DLT}, bölümü Kafka seçer. Okunamayan mesaj ham baytlarıyla, çözülmüş
     * mesaj Avro'yla. Bean: kendi hata işleyicisini kuran servis (okuma modelinin toplu tüketicisi, ADR-0082) aynı
     * kurtarıcıyı kullanır.
     */
    @Bean
    @ConditionalOnMissingBean
    DeadLetterPublishingRecoverer reservationKafkaDeadLetterRecoverer(
            KafkaTemplate<Object, Object> template, RawDeadLetterProducer raw) {
        Map<Class<?>, KafkaOperations<?, ?>> templates = new LinkedHashMap<>();
        templates.put(byte[].class, raw.template());
        templates.put(Object.class, template);
        return new DeadLetterPublishingRecoverer(
                templates, (record, failure) -> new TopicPartition(ReservationTopics.deadLetterOf(record.topic()), -1));
    }

    @Bean
    @ConditionalOnMissingBean(CommonErrorHandler.class)
    DefaultErrorHandler reservationKafkaErrorHandler(
            DeadLetterPublishingRecoverer recoverer, KafkaMessagingProperties messaging) {
        var retry = messaging.retry();
        var backOff = new ExponentialBackOffWithMaxRetries(retry.attempts());
        backOff.setInitialInterval(retry.initialInterval().toMillis());
        backOff.setMultiplier(retry.multiplier());
        backOff.setMaxInterval(retry.maxInterval().toMillis());
        return new DefaultErrorHandler(recoverer, backOff);
    }

    /** Yayının devre kesicisi; kayıt ortak ({@link ReservationCircuitBreakers}, ADR-0069). */
    @Bean
    KafkaPublishCircuit reservationKafkaPublishCircuit(
            ReservationCircuitBreakers breakers, KafkaMessagingProperties messaging) {
        return new KafkaPublishCircuit(breakers, messaging.circuitBreaker());
    }

    /**
     * Boot'un üretici dinleyicisi ({@link LoggingProducerListener}) gönderim hatasında mesajın kendisini de yazar: olay
     * alıcının e-postasını taşır, ERROR satırına düşerdi (ADR-0018: log'da kişisel veri yok). İçerik kapatılır; anahtar,
     * topic ve hata kalır. Servis kendi dinleyicisini verirse ona dokunulmaz.
     */
    @Bean
    static BeanPostProcessor reservationKafkaProducerListenerWithoutContents() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof LoggingProducerListener<?, ?> listener) {
                    listener.setIncludeContents(false);
                }
                return bean;
            }
        };
    }

    /**
     * Tüketici grubunun geriliği (ADR-0087, {@link KafkaConsumerLag}): grubu olan her serviste. Yönetim istemcisi Boot'un
     * {@link KafkaAdmin} ayarlarıyla (aynı bağlantı), kendi istemci adıyla ({@code <client-id>-lag}).
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBean(OpenTelemetry.class)
    @ConditionalOnProperty("spring.kafka.consumer.group-id")
    static class ConsumerLag {

        @Bean(destroyMethod = "close")
        KafkaConsumerLag reservationKafkaConsumerLag(
                KafkaAdmin kafkaAdmin, OpenTelemetry openTelemetry, Environment environment) {
            Map<String, Object> config = new LinkedHashMap<>(kafkaAdmin.getConfigurationProperties());
            config.put(
                    AdminClientConfig.CLIENT_ID_CONFIG,
                    environment.getRequiredProperty(KafkaDefaultsEnvironmentPostProcessor.CLIENT_ID) + "-lag");
            return KafkaConsumerLag.observe(
                    Admin.create(config),
                    environment.getRequiredProperty("spring.kafka.consumer.group-id"),
                    openTelemetry);
        }
    }

    /** Avro'nun sınıf denetimine olay sınıfları eklenir
     * ({@link AvroEventTrust}); Avro yoksa yapılandırma yok. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = "org.apache.avro.util.ClassSecurityValidator")
    static class AvroTrust {

        @Bean
        AvroTrustedEvents reservationAvroTrustedEvents() {
            AvroEventTrust.install();
            return new AvroTrustedEvents();
        }
    }

    /** Güvenilir paketin kurulduğunun işareti; dinleyici ve şablon ondan sonra çalışır. */
    static final class AvroTrustedEvents {}

    /** Ham baytlı DLT üreticisi; uygulama kapanırken bağlantısını kapatır. */
    static final class RawDeadLetterProducer implements DisposableBean {

        private final ProducerFactory<Object, Object> factory;
        private final KafkaTemplate<Object, Object> template;

        RawDeadLetterProducer(ProducerFactory<Object, Object> factory) {
            this.factory = factory;
            this.template = new KafkaTemplate<>(factory);
        }

        KafkaTemplate<Object, Object> template() {
            return template;
        }

        @Override
        public void destroy() throws Exception {
            if (factory instanceof DisposableBean disposable) {
                disposable.destroy();
            }
        }
    }
}
