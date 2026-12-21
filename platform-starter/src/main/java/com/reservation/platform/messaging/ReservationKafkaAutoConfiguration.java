package com.reservation.platform.messaging;

import com.reservation.platform.resilience.ReservationCircuitBreakers;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.kafka.support.LoggingProducerListener;

import java.util.LinkedHashMap;
import java.util.Map;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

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
@AutoConfiguration(after = {KafkaAutoConfiguration.class, ReservationResilienceAutoConfiguration.class})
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

    @Bean
    @ConditionalOnMissingBean(CommonErrorHandler.class)
    DefaultErrorHandler reservationKafkaErrorHandler(
            KafkaTemplate<Object, Object> template, RawDeadLetterProducer raw, KafkaMessagingProperties messaging) {
        Map<Class<?>, KafkaOperations<?, ?>> templates = new LinkedHashMap<>();
        templates.put(byte[].class, raw.template());
        templates.put(Object.class, template);
        var recoverer = new DeadLetterPublishingRecoverer(
                templates, (record, failure) -> new TopicPartition(ReservationTopics.deadLetterOf(record.topic()), -1));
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

    /** Avro'nun sınıf denetimine olay sınıfları eklenir ({@link AvroEventTrust}); Avro yoksa yapılandırma yok. */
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
