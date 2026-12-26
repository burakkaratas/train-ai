package com.reservation.booking.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.in.ProviderCancellations;
import com.reservation.events.inventory.CatalogEvent;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import sh.stubborn.contract.stubrunner.StubTrigger;
import sh.stubborn.contract.stubrunner.spring.AutoConfigureStubRunner;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;

/**
 * booking'in katalog dinleyicisi (ADR-0094), inventory'nin booking için yazdığı katalog olayı sözleşmelerine karşı
 * ({@code inventory-service/.../contracts/booking/catalog}): etkinliğin iptali etkinliğin, kaynağın kapatılması kaynağın
 * onaylı rezervasyonlarını iptale sokar. Broker, kayıt servisi ve Docker yok; giriş portu kaydedici.
 */
@SpringBootTest(
        classes = CatalogEventContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(ids = "com.reservation:inventory-service", generateStubs = true)
class CatalogEventContractTest {

    static final String PREFIX = "0193f0a0-0000-7000-8000-0000000000";

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingCancellations cancellations;

    @BeforeEach
    void clear() {
        cancellations.calls.clear();
    }

    @Test
    void aCancelledEventCancelsItsBookings() {
        assertThat(trigger.trigger("booking_event_cancelled")).isTrue();

        assertThat(cancellations.calls).containsExactly("event " + PREFIX + "c6");
    }

    @Test
    void aClosedResourceCancelsItsBookings() {
        assertThat(trigger.trigger("booking_resource_closed")).isTrue();

        assertThat(cancellations.calls).containsExactly("resource " + PREFIX + "f6");
    }

    /** Giriş portunun kaydedicisi. */
    static final class RecordingCancellations implements ProviderCancellations {

        final List<String> calls = new CopyOnWriteArrayList<>();

        @Override
        public int eventCancelled(UUID eventId) {
            calls.add("event " + eventId);
            return 1;
        }

        @Override
        public int resourceClosed(UUID resourceId) {
            calls.add("resource " + resourceId);
            return 1;
        }
    }

    /** Dinleyici, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import(CatalogEventListener.class)
    static class Slice {

        @Bean
        RecordingCancellations cancellations() {
            return new RecordingCancellations();
        }

        @Bean
        MessageVerifierSender<Object> catalogSender(CatalogEventListener catalog) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    CatalogEventListener.TOPIC,
                    payload -> catalog.on(ConsumerMessages.read(payload, CatalogEvent.class))));
        }
    }
}
