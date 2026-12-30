package com.reservation.reporting.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.inventory.CatalogEvent;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.membership.MembershipEvent;
import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.platform.contract.ConsumerMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import com.reservation.reporting.application.port.in.ChangeIngest;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingStatus;
import com.reservation.reporting.domain.CatalogChange;
import com.reservation.reporting.domain.CatalogStatus;
import com.reservation.reporting.domain.MembershipChange;
import com.reservation.reporting.domain.MembershipFee;
import com.reservation.reporting.domain.MembershipState;
import com.reservation.reporting.domain.PaymentChange;
import com.reservation.reporting.domain.PaymentOutcome;
import com.reservation.reporting.domain.SaleChange;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import sh.stubborn.contract.stubrunner.StubTrigger;
import sh.stubborn.contract.stubrunner.spring.AutoConfigureStubRunner;
import sh.stubborn.contract.verifier.messaging.MessageVerifierSender;

/**
 * reporting'in toplu dinleyicileri, booking'in, payment'ın, inventory'nin ve membership'in reporting için yazdığı mesaj sözleşmelerine
 * karşı (ADR-0048, ADR-0082, ADR-0083; {@code <üretici>/src/contractTest/resources/contracts/reporting}).
 * Stub runner gövdeyi şemayla Avro'ya çevirir, kayıt üretilen sınıfa okunur ve tek kayıtlık bir parti olarak dinleyiciye
 * verilir. Broker, kayıt servisi ve ClickHouse yok; besleme portu kaydedici, DLT'ye giden olmamalı.
 */
@SpringBootTest(
        classes = ReadModelEventsContractTest.Slice.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.autoconfigure.exclude="
                + "sh.stubborn.contract.verifier.messaging.avro.KafkaAvroContractVerifierConfiguration")
@AutoConfigureStubRunner(
        ids = {
            "com.reservation:booking-service",
            "com.reservation:payment-service",
            "com.reservation:inventory-service",
            "com.reservation:membership-service"
        },
        generateStubs = true)
class ReadModelEventsContractTest {

    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");

    @Autowired
    StubTrigger trigger;

    @Autowired
    RecordingIngest ingest;

    @BeforeEach
    void clear() {
        ingest.bookings.clear();
        ingest.payments.clear();
        ingest.catalog.clear();
        ingest.sales.clear();
        ingest.memberships.clear();
        ingest.fees.clear();
        ingest.deadLetters.clear();
    }

    @Test
    void aCreatedBookingIsItsFirstVersion() {
        assertThat(trigger.trigger("reporting_booking_created")).isTrue();

        assertThat(ingest.bookings).singleElement().satisfies(change -> {
            assertThat(change.version()).isEqualTo(1);
            assertThat(change.state().bookingId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000b7"));
            assertThat(change.state().providerId()).isEqualTo(PROVIDER);
            assertThat(change.state().status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
            assertThat(change.state().allocation()).isEqualTo(AllocationKind.QUANTITY);
            assertThat(change.state().section()).isEqualTo("FLOOR");
            assertThat(change.state().amount()).isEqualByComparingTo("480.00");
            assertThat(change.state().updatedAt()).isEqualTo(Instant.parse("2026-12-21T10:00:00Z"));
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aConfirmedRangeBookingCarriesItsResourceAndVersion() {
        assertThat(trigger.trigger("reporting_booking_confirmed")).isTrue();

        assertThat(ingest.bookings).singleElement().satisfies(change -> {
            assertThat(change.version()).isEqualTo(3);
            assertThat(change.state().status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(change.state().allocation()).isEqualTo(AllocationKind.RANGE);
            assertThat(change.state().resourceId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000f8"));
            assertThat(change.state().eventId()).isNull();
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    /** İptal (ADR-0094): son durum CANCELLED, sürüm 5. */
    @Test
    void aCancelledBookingIsItsLastVersion() {
        assertThat(trigger.trigger("reporting_booking_cancelled")).isTrue();

        assertThat(ingest.bookings).singleElement().satisfies(change -> {
            assertThat(change.version()).isEqualTo(5);
            assertThat(change.state().status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(change.state().allocation()).isEqualTo(AllocationKind.SLOT);
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aCapturedPaymentCarriesTheProviderTheAmountAndTheVersion() {
        assertThat(trigger.trigger("reporting_payment_captured")).isTrue();

        assertThat(ingest.payments).singleElement().satisfies(change -> {
            assertThat(change.outcome()).isEqualTo(PaymentOutcome.CAPTURED);
            assertThat(change.providerId()).isEqualTo(PROVIDER);
            assertThat(change.signedAmount()).isEqualByComparingTo("480.00");
            assertThat(change.currency()).isEqualTo("TRY");
            assertThat(change.version()).isEqualTo(2);
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aRefundCountsNegative() {
        assertThat(trigger.trigger("reporting_payment_refunded")).isTrue();

        assertThat(ingest.payments).singleElement().satisfies(change -> {
            assertThat(change.outcome()).isEqualTo(PaymentOutcome.REFUNDED);
            assertThat(change.signedAmount()).isEqualByComparingTo("-480.00");
            assertThat(change.version()).isEqualTo(3);
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void slotsAreSoldPerSection() {
        assertThat(trigger.trigger("reporting_slots_sold")).isTrue();

        assertThat(ingest.sales).singleElement().satisfies(sale -> {
            assertThat(sale.providerId()).isEqualTo(PROVIDER);
            assertThat(sale.bookingId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000b6"));
            assertThat(sale.allocation()).isEqualTo(AllocationKind.SLOT);
            assertThat(sale.eventId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000c6"));
            assertThat(sale.sections())
                    .containsExactly(new SaleChange.SoldSection("A", 2), new SaleChange.SoldSection("B", 1));
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aRangeIsSoldWithItsTimes() {
        assertThat(trigger.trigger("reporting_range_sold")).isTrue();

        assertThat(ingest.sales).singleElement().satisfies(sale -> {
            assertThat(sale.allocation()).isEqualTo(AllocationKind.RANGE);
            assertThat(sale.resourceId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000f7"));
            assertThat(sale.rangeStart()).isEqualTo(Instant.parse("2026-12-24T18:00:00Z"));
            assertThat(sale.rangeEnd()).isEqualTo(Instant.parse("2026-12-24T20:00:00Z"));
            assertThat(sale.sections()).isEmpty();
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    /** Geri alınan aralık (ADR-0094): satırı aralıksız yazılır, doluluk düşer. */
    @Test
    void aReleasedRangeLosesItsTimes() {
        assertThat(trigger.trigger("reporting_range_released")).isTrue();

        assertThat(ingest.sales).singleElement().satisfies(sale -> {
            assertThat(sale.bookingId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000b8"));
            assertThat(sale.allocation()).isEqualTo(AllocationKind.RANGE);
            assertThat(sale.resourceId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000f1"));
            assertThat(sale.rangeStart()).isNull();
            assertThat(sale.rangeEnd()).isNull();
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aResourceBringsItsCapacities() {
        assertThat(trigger.trigger("reporting_resource_defined")).isTrue();

        assertThat(ingest.catalog).singleElement().isInstanceOfSatisfying(CatalogChange.ResourceDefined.class, r -> {
            assertThat(r.providerId()).isEqualTo(PROVIDER);
            assertThat(r.resourceId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000f6"));
            assertThat(r.sections())
                    .containsExactly(
                            new CatalogChange.SectionCapacity("A", 3, true),
                            new CatalogChange.SectionCapacity("FLOOR", 500, false));
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aPublishedEventIsItsFirstPublishedVersion() {
        assertThat(trigger.trigger("reporting_event_published")).isTrue();

        assertThat(ingest.catalog).singleElement().isInstanceOfSatisfying(CatalogChange.EventChanged.class, e -> {
            assertThat(e.eventId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000c6"));
            assertThat(e.resourceId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-0000000000f6"));
            assertThat(e.status()).isEqualTo(CatalogStatus.PUBLISHED);
            assertThat(e.version()).isEqualTo(1);
            assertThat(e.startsAt()).isEqualTo(Instant.parse("2026-12-24T19:00:00Z"));
            assertThat(e.endsAt()).isEqualTo(Instant.parse("2026-12-24T22:00:00Z"));
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    /** Üyelik (ADR-0107): başladığı an olaydan, bitmemiş. */
    @Test
    void anActivatedMembershipIsCounted() {
        assertThat(trigger.trigger("reporting_membership_activated")).isTrue();

        assertThat(ingest.memberships).singleElement().satisfies(change -> {
            assertThat(change.membershipId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-000000000071"));
            assertThat(change.providerId()).isEqualTo(PROVIDER);
            assertThat(change.planId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-000000000061"));
            assertThat(change.state()).isEqualTo(MembershipState.ACTIVE);
            assertThat(change.startedAt()).isEqualTo(Instant.parse("2026-12-29T10:01:00Z"));
            assertThat(change.endedAt()).isNull();
            assertThat(change.version()).isEqualTo(1);
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    @Test
    void aCanceledMembershipLeftWhenItsPeriodEnded() {
        assertThat(trigger.trigger("reporting_membership_canceled")).isTrue();

        assertThat(ingest.memberships).singleElement().satisfies(change -> {
            assertThat(change.state()).isEqualTo(MembershipState.CANCELED);
            assertThat(change.startedAt()).isEqualTo(Instant.parse("2026-12-29T10:01:00Z"));
            assertThat(change.endedAt()).isEqualTo(Instant.parse("2027-01-29T10:01:00Z"));
            assertThat(change.version()).isEqualTo(3);
        });
        assertThat(ingest.deadLetters).isEmpty();
    }

    /** Plan geliri (ADR-0107) rezervasyonun ödemelerine yazılmaz. */
    @Test
    void aCapturedMembershipFeeIsPlanRevenue() {
        assertThat(trigger.trigger("reporting_membership_fee_captured")).isTrue();

        assertThat(ingest.fees).singleElement().satisfies(fee -> {
            assertThat(fee.providerId()).isEqualTo(PROVIDER);
            assertThat(fee.membershipId()).isEqualTo(UUID.fromString("0193f0a0-0000-7000-8000-000000000071"));
            assertThat(fee.amount()).isEqualByComparingTo("480.00");
            assertThat(fee.currency()).isEqualTo("TRY");
        });
        assertThat(ingest.payments).isEmpty();
        assertThat(ingest.deadLetters).isEmpty();
    }

    /** Besleme portunun ve DLT kurtarıcısının kaydedicisi. */
    static final class RecordingIngest implements ChangeIngest {

        final List<BookingChange> bookings = new CopyOnWriteArrayList<>();
        final List<PaymentChange> payments = new CopyOnWriteArrayList<>();
        final List<CatalogChange> catalog = new CopyOnWriteArrayList<>();
        final List<SaleChange> sales = new CopyOnWriteArrayList<>();
        final List<MembershipChange> memberships = new CopyOnWriteArrayList<>();
        final List<MembershipFee> fees = new CopyOnWriteArrayList<>();
        final List<String> deadLetters = new CopyOnWriteArrayList<>();

        @Override
        public void bookings(List<BookingChange> changes) {
            bookings.addAll(changes);
        }

        @Override
        public void payments(List<PaymentChange> changes) {
            payments.addAll(changes);
        }

        @Override
        public void catalog(List<CatalogChange> changes) {
            catalog.addAll(changes);
        }

        @Override
        public void sales(List<SaleChange> changes) {
            sales.addAll(changes);
        }

        @Override
        public void memberships(List<MembershipChange> changes) {
            memberships.addAll(changes);
        }

        @Override
        public void membershipFees(List<MembershipFee> charged) {
            fees.addAll(charged);
        }
    }

    /** Dinleyiciler, kaydedici ve sözleşmenin mesajını tek kayıtlık parti olarak dinleyiciye ileten gönderici. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @Import({
        BookingEventListener.class,
        PaymentEventListener.class,
        SaleEventListener.class,
        CatalogEventListener.class,
        MembershipEventListener.class,
        MembershipPaymentEventListener.class
    })
    static class Slice {

        @Bean
        RecordingIngest ingest() {
            return new RecordingIngest();
        }

        @Bean
        ConsumerRecordRecoverer deadLetters(RecordingIngest ingest) {
            return (record, cause) -> ingest.deadLetters.add(record.topic() + " " + cause);
        }

        @Bean
        MessageVerifierSender<Object> readModelEventSender(
                BookingEventListener bookings,
                PaymentEventListener payments,
                SaleEventListener sales,
                CatalogEventListener catalog,
                MembershipEventListener memberships,
                MembershipPaymentEventListener fees) {
            AvroEventTrust.install();
            return ConsumerMessages.sender(Map.of(
                    BookingEventListener.TOPIC,
                    payload -> bookings.on(List.of(new ConsumerRecord<>(
                            BookingEventListener.TOPIC,
                            0,
                            0,
                            "key",
                            ConsumerMessages.read(payload, BookingEvent.class)))),
                    PaymentEventListener.TOPIC,
                    payload -> payments.on(List.of(new ConsumerRecord<>(
                            PaymentEventListener.TOPIC,
                            0,
                            0,
                            "key",
                            ConsumerMessages.read(payload, PaymentEvent.class)))),
                    SaleEventListener.TOPIC,
                    payload -> sales.on(List.of(new ConsumerRecord<>(
                            SaleEventListener.TOPIC, 0, 0, "key", ConsumerMessages.read(payload, SaleEvent.class)))),
                    CatalogEventListener.TOPIC,
                    payload -> catalog.on(List.of(new ConsumerRecord<>(
                            CatalogEventListener.TOPIC,
                            0,
                            0,
                            "key",
                            ConsumerMessages.read(payload, CatalogEvent.class)))),
                    MembershipEventListener.TOPIC,
                    payload -> memberships.on(List.of(new ConsumerRecord<>(
                            MembershipEventListener.TOPIC,
                            0,
                            0,
                            "key",
                            ConsumerMessages.read(payload, MembershipEvent.class)))),
                    MembershipPaymentEventListener.TOPIC,
                    payload -> fees.on(List.of(new ConsumerRecord<>(
                            MembershipPaymentEventListener.TOPIC,
                            0,
                            0,
                            "key",
                            ConsumerMessages.read(payload, MembershipPaymentEvent.class))))));
        }
    }
}
