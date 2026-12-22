package com.reservation.inventory.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SectionCode;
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
 * inventory'nin dinleyicileri (ADR-0074), booking'in ve payment'ın inventory için yazdığı olay sözleşmelerine karşı
 * ({@code booking-service/.../contracts/inventory}, {@code payment-service/.../contracts/inventory/events}): rezervasyonun
 * ayırması saklanır, para alınınca satılır. Broker, kayıt servisi ve Docker yok; satış portu kaydedici.
 */
@SpringBootTest(
        classes = SaleTriggerContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(
        ids = {"com.reservation:booking-service", "com.reservation:payment-service"},
        generateStubs = true)
class SaleTriggerContractTest {

    static final String PREFIX = "0193f0a0-0000-7000-8000-0000000000";
    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingSales sales;

    @BeforeEach
    void clear() {
        sales.allocations.clear();
        sales.paid.clear();
    }

    @Test
    void aCreatedBookingsSlotAllocationIsKept() {
        assertThat(trigger.trigger("booking_created")).isTrue();

        assertThat(sales.allocations)
                .containsExactly(new BookingAllocation(
                        id("b1"), CUSTOMER, new HoldId(id("d1")), new Target.Slot(new EventId(id("c1")))));
    }

    @Test
    void aPaymentRequestsQuantityAllocationIsKept() {
        assertThat(trigger.trigger("payment_requested")).isTrue();

        assertThat(sales.allocations)
                .containsExactly(new BookingAllocation(
                        id("b3"),
                        CUSTOMER,
                        new HoldId(id("d3")),
                        new Target.Quantity(new EventId(id("c3")), new SectionCode("FLOOR"))));
    }

    @Test
    void aCapturedPaymentSellsTheHold() {
        assertThat(trigger.trigger("payment_captured")).isTrue();

        assertThat(sales.paid).containsExactly(id("b3") + " " + id("93"));
    }

    private static UUID id(String suffix) {
        return UUID.fromString(PREFIX + suffix);
    }

    /** Satış portunun kaydedicisi. */
    static final class RecordingSales implements BookingSales {

        final List<BookingAllocation> allocations = new CopyOnWriteArrayList<>();
        final List<String> paid = new CopyOnWriteArrayList<>();

        @Override
        public void allocated(BookingAllocation allocation) {
            allocations.add(allocation);
        }

        @Override
        public void paid(UUID bookingId, UUID paymentId) {
            paid.add(bookingId + " " + paymentId);
        }
    }

    /** Dinleyiciler, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import({BookingEventListener.class, PaymentEventListener.class})
    static class Slice {

        @Bean
        RecordingSales sales() {
            return new RecordingSales();
        }

        @Bean
        MessageVerifierSender<Object> eventSender(BookingEventListener bookings, PaymentEventListener payments) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    BookingEventListener.TOPIC,
                    payload -> bookings.on(ConsumerMessages.read(payload, BookingEvent.class)),
                    PaymentEventListener.TOPIC,
                    payload -> payments.on(ConsumerMessages.read(payload, PaymentEvent.class))));
        }
    }
}
