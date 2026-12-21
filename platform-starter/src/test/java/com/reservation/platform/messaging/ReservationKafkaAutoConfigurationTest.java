package com.reservation.platform.messaging;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.ProducerFactory;

import com.reservation.platform.resilience.ReservationCircuitBreakers;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import org.springframework.kafka.support.LoggingProducerListener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mock;

import com.reservation.events.sample.SampleEvent;
import com.reservation.platform.messaging.ReservationKafkaAutoConfiguration.AvroTrustedEvents;
import com.reservation.platform.messaging.ReservationKafkaAutoConfiguration.RawDeadLetterProducer;
import java.net.URI;
import org.apache.avro.util.ClassSecurityValidator;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;

/** Hata işleyici, ham baytlı DLT üreticisi, yayının devresi ve üretici dinleyicisi (ADR-0072); broker'a bağlanılmaz. */
class ReservationKafkaAutoConfigurationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(
                    AutoConfigurations.of(
                            KafkaAutoConfiguration.class,
                            ReservationResilienceAutoConfiguration.class,
                            ReservationKafkaAutoConfiguration.class));

    @Test
    void withoutClientIdThereIsNoErrorHandler() {
        context.run(started -> assertThat(started)
                .doesNotHaveBean(DefaultErrorHandler.class)
                .doesNotHaveBean(RawDeadLetterProducer.class));
    }

    @Test
    void aClientIdBringsTheErrorHandlerAndKeepsBootsTemplate() {
        context.withPropertyValues("reservation.kafka.client-id=booking", "spring.kafka.client-id=booking")
                .run(started -> {
                    assertThat(started).hasSingleBean(DefaultErrorHandler.class);
                    assertThat(started).hasSingleBean(KafkaTemplate.class);
                });
    }

    /** Yayının devresi ortak kayıtta, adı "kafka": HTTP ve Redis devreleriyle aynı log ve sayaçlar. */
    @Test
    void thePublishCircuitIsInTheSharedRegistry() {
        context.withPropertyValues(
                        "reservation.kafka.client-id=booking",
                        "spring.kafka.client-id=booking",
                        "reservation.kafka.circuit-breaker.sliding-window-size=4")
                .run(started -> {
                    var circuit = started.getBean(KafkaPublishCircuit.class).circuitBreaker();
                    assertThat(circuit.getName()).isEqualTo(KafkaPublishCircuit.NAME);
                    assertThat(circuit.getCircuitBreakerConfig().getSlidingWindowSize()).isEqualTo(4);
                    assertThat(started.getBean(ReservationCircuitBreakers.class)
                                    .registry()
                                    .find(KafkaPublishCircuit.NAME))
                            .contains(circuit);
                });
    }

    /** Boot'un üretici dinleyicisi gönderim hatasında mesajı yazmaz: olay alıcının e-postasını taşır. */
    @Test
    void theProducerListenerDoesNotLogTheMessage() {
        context.withPropertyValues("reservation.kafka.client-id=booking", "spring.kafka.client-id=booking")
                .run(started -> assertThat(started.getBean(LoggingProducerListener.class))
                        .extracting("includeContents")
                        .isEqualTo(false));
    }

    /** Okunamayan mesajın değeri çözülemedi: ham baytlarıyla, servisin adının "-dlt" ekiyle yazılır. */
    @Test
    void theRawProducerWritesBytesUnderItsOwnClientId() {
        context.withPropertyValues("reservation.kafka.client-id=booking", "spring.kafka.client-id=booking")
                .run(started -> {
                    var properties = started.getBean(RawDeadLetterProducer.class)
                            .template()
                            .getProducerFactory()
                            .getConfigurationProperties();
                    assertThat(properties.get(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG))
                            .isEqualTo(ByteArraySerializer.class);
                    assertThat(properties.get(ProducerConfig.CLIENT_ID_CONFIG)).isEqualTo("booking-dlt");
                });
    }

    /** Ham baytlı üretici uygulama kapanırken bağlantısını kapatır; kapatılamayan fabrikada bir şey yapmaz. */
    @Test
    void theRawProducerClosesItsFactory() throws Exception {
        DefaultKafkaProducerFactory<Object, Object> closable = mock();
        new RawDeadLetterProducer(closable).destroy();
        verify(closable).destroy();

        ProducerFactory<Object, Object> plain = mock();
        assertThatNoException().isThrownBy(() -> new RawDeadLetterProducer(plain).destroy());
    }

    /** Servis kendi hata işleyicisini verirse platformunki geri çekilir. */
    @Test
    void aServiceErrorHandlerWins() {
        CommonErrorHandler own = mock(CommonErrorHandler.class);
        context.withPropertyValues("reservation.kafka.client-id=booking")
                .withBean(CommonErrorHandler.class, () -> own)
                .run(started -> assertThat(started.getBean(CommonErrorHandler.class)).isSameAs(own));
    }

    /**
     * Avro adı şemadan gelen sınıfı denetler (CVE-2024-47561): olay sınıflarının paketi güvenilir, varsayılanlar
     * (java.lang) kalır, başka paket eklenmez.
     */
    @Test
    void generatedEventClassesAreTrustedByAvro() {
        context.withPropertyValues("reservation.kafka.client-id=booking").run(started -> {
            assertThat(started).hasSingleBean(AvroTrustedEvents.class);
            var trusted = ClassSecurityValidator.getGlobal();
            assertThat(trusted.isTrusted(SampleEvent.class)).isTrue();
            assertThat(trusted.isTrusted(String.class)).isTrue();
            assertThat(trusted.isTrusted(URI.class)).isFalse();
            assertThat(trusted.isTrusted(ReservationTopics.class)).isFalse();
        });
    }
}
