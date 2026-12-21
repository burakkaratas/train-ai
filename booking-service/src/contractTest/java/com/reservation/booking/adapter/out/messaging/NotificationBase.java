package com.reservation.booking.adapter.out.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.events.booking.BookingEvent;
import com.reservation.platform.messaging.AvroEventTrust;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import sh.stubborn.contract.verifier.converter.YamlContract;
import sh.stubborn.contract.verifier.messaging.ContractMessage;
import sh.stubborn.contract.verifier.messaging.MessageVerifierReceiver;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;
import sh.stubborn.contract.verifier.messaging.internal.ContractVerifierMessaging;
import sh.stubborn.contract.verifier.messaging.internal.ContractVerifierObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * notification'ın sözleşmesinin üretici tarafı (ADR-0048, ADR-0072): sözleşmenin tetiği yayıncıyı
 * ({@link KafkaBookingEvents}) gerçek eşlemesiyle çağırır, broker yerine şablon yakalar; üretilen test yakalanan olayı
 * sözleşmenin gövdesine karşı sınar. Docker ve broker yok. Gövde olay kaydının alanları (Avro'nun iç alanları hariç).
 */
@SpringJUnitConfig(NotificationBase.Messaging.class)
public abstract class NotificationBase {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");

    /** Yayıncının şablonu: gönderilen son kaydı tutar, gönderimi başarılı sayar. */
    static final AtomicReference<@Nullable ContractMessage> SENT = new AtomicReference<>();

    private KafkaBookingEvents events;

    @BeforeEach
    @SuppressWarnings("unchecked")
    protected void publisher() {
        AvroEventTrust.install();
        SENT.set(null);
        KafkaTemplate<String, BookingEvent> kafka = mock(KafkaTemplate.class);
        when(kafka.send(eq(KafkaBookingEvents.TOPIC), anyString(), any(BookingEvent.class)))
                .thenAnswer(call -> {
                    SENT.set(new Sent(call.getArgument(2), Map.of(KafkaHeaders.KEY, call.getArgument(1))));
                    return CompletableFuture.<SendResult<String, BookingEvent>>completedFuture(null);
                });
        events = new KafkaBookingEvents(
                kafka, new KafkaPublishCircuit(ReservationCircuitBreakers.noop(), CircuitBreakerSettings.defaults()));
    }

    public void bookingCreated() {
        Instant now = Instant.parse("2026-12-21T10:00:00Z");
        var hold = new HoldRef.Slot(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000c1"),
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d1"));
        events.publish(
                open(
                        "0193f0a0-0000-7000-8000-0000000000b1",
                        hold,
                        "250",
                        new Contact("john@reservation.test", "en"),
                        now),
                now);
    }

    public void bookingExpired() {
        Instant now = Instant.parse("2026-12-21T10:00:00Z");
        var hold = new HoldRef.Range(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000f1"),
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d2"));
        Booking open = open(
                "0193f0a0-0000-7000-8000-0000000000b2", hold, "1200", new Contact("ayse@reservation.test", null), now);
        events.publish(open.expired(), now.plusSeconds(600));
    }

    private static Booking open(String id, HoldRef hold, String amount, Contact contact, Instant now) {
        HoldQuote quote = new HoldQuote(
                hold.holdId(), CUSTOMER, PROVIDER, Money.of(new BigDecimal(amount), "TRY"), now.plusSeconds(600));
        return Booking.open(new BookingId(UUID.fromString(id)), CUSTOMER, contact, hold, quote, now);
    }

    /** Yakalanan kayıt: değeri (olay) ve anahtarı ({@code kafka_messageKey}). */
    static final class Sent implements ContractMessage {

        private final Object payload;
        private final Map<String, Object> headers;

        Sent(Object payload, Map<String, Object> headers) {
            this.payload = payload;
            this.headers = headers;
        }

        @Override
        public Object getPayload() {
            return payload;
        }

        @Override
        public Map<String, Object> getHeaders() {
            return headers;
        }
    }

    /** Üretilen testin iki alanı: yakalanan mesajı veren doğrulayıcı ve gövdeyi JSON'a çeviren eşleyici. */
    @Configuration(proxyBeanMethods = false)
    static class Messaging {

        @Bean
        ContractVerifierMessaging<ContractMessage> contractVerifierMessaging() {
            MessageVerifierReceiver<ContractMessage> receiver = new MessageVerifierReceiver<>() {
                @Override
                public @Nullable ContractMessage receive(
                        String destination, long timeout, TimeUnit unit, @Nullable YamlContract contract) {
                    return receive(destination, contract);
                }

                @Override
                public @Nullable ContractMessage receive(String destination, @Nullable YamlContract contract) {
                    return destination.equals(KafkaBookingEvents.TOPIC) ? SENT.get() : null;
                }
            };
            MessageVerifierSender<ContractMessage> sender = new MessageVerifierSender<>() {
                @Override
                public void send(ContractMessage message, String destination, @Nullable YamlContract contract) {
                    throw new UnsupportedOperationException("booking dinlemez");
                }

                @Override
                public <T> void send(
                        T payload,
                        @Nullable Map<String, Object> headers,
                        String destination,
                        @Nullable YamlContract contract) {
                    throw new UnsupportedOperationException("booking dinlemez");
                }
            };
            return new ContractVerifierMessaging<>(sender, receiver);
        }

        /** Avro kaydının iç alanları (şema, SpecificData) gövdeye girmez; Stubborn'un Avro karışımı (mixin) ile. */
        @Bean
        ContractVerifierObjectMapper contractVerifierObjectMapper() {
            return new ContractVerifierObjectMapper(JsonMapper.builder()
                    .addMixIn(org.apache.avro.specific.SpecificRecordBase.class, AvroInternals.class)
                    .build());
        }

        @com.fasterxml.jackson.annotation.JsonIgnoreProperties({"schema", "specificData", "classSchema", "conversion"})
        interface AvroInternals {}
    }
}
