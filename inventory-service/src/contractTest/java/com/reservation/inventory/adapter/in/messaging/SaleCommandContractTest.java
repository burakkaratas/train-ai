package com.reservation.inventory.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.saga.InventoryCommand;
import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ResourceId;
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
 * inventory'nin komut dinleyicisi (ADR-0076), saga'nın inventory için yazdığı komut sözleşmelerine karşı
 * ({@code saga-service/.../contracts/inventory}): parası alınan rezervasyonun tutması, komuttaki ayırmayla müşteri
 * adına satılır; üç ayırma türü. İptal edilenin satışı geri alınır (ADR-0094). Broker, kayıt servisi ve Docker yok; satış portu kaydedici.
 */
@SpringBootTest(
        classes = SaleCommandContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(ids = "com.reservation:saga-service", generateStubs = true)
class SaleCommandContractTest {

    static final String PREFIX = "0193f0a0-0000-7000-8000-0000000000";
    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingSales sales;

    @BeforeEach
    void clear() {
        sales.sold.clear();
        sales.released.clear();
    }

    @Test
    void aSlotSaleIsSoldWithItsAllocation() {
        assertThat(trigger.trigger("inventory_confirm_slot")).isTrue();

        assertThat(sales.sold)
                .containsExactly(new Sold(
                        new BookingAllocation(
                                id("b1"), CUSTOMER, new HoldId(id("d1")), new Target.Slot(new EventId(id("c1")))),
                        id("91")));
    }

    @Test
    void aQuantitySaleIsSoldWithItsAllocation() {
        assertThat(trigger.trigger("inventory_confirm_quantity")).isTrue();

        assertThat(sales.sold)
                .containsExactly(new Sold(
                        new BookingAllocation(
                                id("b3"),
                                CUSTOMER,
                                new HoldId(id("d3")),
                                new Target.Quantity(new EventId(id("c3")), new SectionCode("FLOOR"))),
                        id("93")));
    }

    @Test
    void aRangeSaleIsSoldWithItsAllocation() {
        assertThat(trigger.trigger("inventory_confirm_range")).isTrue();

        assertThat(sales.sold)
                .containsExactly(new Sold(
                        new BookingAllocation(
                                id("b2"), CUSTOMER, new HoldId(id("d2")), new Target.Range(new ResourceId(id("f1")))),
                        id("92")));
    }

    /** İptal (ADR-0094): aralık satışı geri alınır, iptalin nedeniyle (iade kuralı için). */
    @Test
    void aReleaseIsReleasedWithItsAllocationAndReason() {
        assertThat(trigger.trigger("inventory_release_range")).isTrue();

        assertThat(sales.sold).isEmpty();
        assertThat(sales.released)
                .containsExactly(new Released(
                        new BookingAllocation(
                                id("b8"), CUSTOMER, new HoldId(id("d8")), new Target.Range(new ResourceId(id("f1")))),
                        id("98"),
                        "CUSTOMER"));
    }

    private static UUID id(String suffix) {
        return UUID.fromString(PREFIX + suffix);
    }

    record Sold(BookingAllocation allocation, UUID paymentId) {}

    record Released(BookingAllocation allocation, UUID paymentId, String reason) {}

    /** Satış portunun kaydedicisi. */
    static final class RecordingSales implements BookingSales {

        final List<Sold> sold = new CopyOnWriteArrayList<>();
        final List<Released> released = new CopyOnWriteArrayList<>();

        @Override
        public void sell(BookingAllocation allocation, UUID paymentId) {
            sold.add(new Sold(allocation, paymentId));
        }

        @Override
        public void release(BookingAllocation allocation, UUID paymentId, String reason) {
            released.add(new Released(allocation, paymentId, reason));
        }
    }

    /** Dinleyici, kaydedici ve sözleşmenin mesajını dinleyiciye ileten gönderici; başka bean yok. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import(InventoryCommandListener.class)
    static class Slice {

        @Bean
        RecordingSales sales() {
            return new RecordingSales();
        }

        @Bean
        MessageVerifierSender<Object> commandSender(InventoryCommandListener commands) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    InventoryCommandListener.TOPIC,
                    payload -> commands.on(ConsumerMessages.read(payload, InventoryCommand.class))));
        }
    }
}
