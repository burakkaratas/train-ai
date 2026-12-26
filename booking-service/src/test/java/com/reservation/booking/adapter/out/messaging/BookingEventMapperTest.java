package com.reservation.booking.adapter.out.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.CancellationReason;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.SlotAllocation;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Rezervasyondan olaya (ADR-0072): her alan, her ayırma türü ve her durum. */
class BookingEventMapperTest {

    static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");
    static final UUID CUSTOMER = UUID.randomUUID();
    static final UUID PROVIDER = UUID.randomUUID();
    static final UUID EVENT = UUID.randomUUID();
    static final UUID RESOURCE = UUID.randomUUID();
    static final UUID HOLD = UUID.randomUUID();
    static final UUID EVENT_ID = UUID.randomUUID();

    @Test
    void theEventCarriesTheBooking() {
        Booking booking = open(new HoldRef.Slot(EVENT, HOLD), "250", new Contact("ayse@reservation.test", "en"));

        BookingEvent event = BookingEventMapper.toEvent(booking, EVENT_ID, NOW.plusSeconds(5));

        assertThat(event.getEventId()).isEqualTo(EVENT_ID.toString());
        assertThat(event.getType()).isEqualTo(BookingEventType.CREATED);
        assertThat(event.getOccurredAt()).isEqualTo(NOW.plusSeconds(5));
        assertThat(event.getBookingId()).isEqualTo(booking.id().value().toString());
        assertThat(event.getCustomerId()).isEqualTo(CUSTOMER.toString());
        assertThat(event.getProviderId()).isEqualTo(PROVIDER.toString());
        assertThat(event.getExpiresAt()).isEqualTo(booking.expiresAt());
        assertThat(event.getRecipient().getEmail()).isEqualTo("ayse@reservation.test");
        assertThat(event.getRecipient().getLocale()).isEqualTo("en");
    }

    /** Şemanın tutarı decimal(12, 2): ölçek her zaman 2 (250 → 250.00); para birimi ISO 4217. */
    @Test
    void theAmountHasTheScaleOfTheSchema() {
        BookingEvent event =
                BookingEventMapper.toEvent(open(new HoldRef.Slot(EVENT, HOLD), "250", Contact.NONE), EVENT_ID, NOW);

        assertThat(event.getPrice().getAmount()).isEqualTo(new BigDecimal("250.00"));
        assertThat(event.getPrice().getAmount().scale()).isEqualTo(2);
        assertThat(event.getPrice().getCurrency()).isEqualTo("TRY");
    }

    @Test
    void eachKindHasItsOwnAllocation() {
        assertThat(allocationOf(new HoldRef.Slot(EVENT, HOLD)))
                .isEqualTo(new SlotAllocation(EVENT.toString(), HOLD.toString()));
        assertThat(allocationOf(new HoldRef.Quantity(EVENT, "SAHA", HOLD)))
                .isEqualTo(new QuantityAllocation(EVENT.toString(), "SAHA", HOLD.toString()));
        assertThat(allocationOf(new HoldRef.Range(RESOURCE, HOLD)))
                .isEqualTo(new RangeAllocation(RESOURCE.toString(), HOLD.toString()));
    }

    @Test
    void theTypeFollowsTheStatus() {
        Booking pending = open(new HoldRef.Slot(EVENT, HOLD), "250", Contact.NONE);
        UUID payment = UUID.randomUUID();

        assertThat(typeOf(pending)).isEqualTo(BookingEventType.CREATED);
        assertThat(typeOf(pending.paying().confirmed(payment))).isEqualTo(BookingEventType.CONFIRMED);
        assertThat(typeOf(pending.paying().failed(payment))).isEqualTo(BookingEventType.FAILED);
        assertThat(typeOf(pending.expired())).isEqualTo(BookingEventType.EXPIRED);
        assertThat(typeOf(pending.paying())).isEqualTo(BookingEventType.PAYMENT_REQUESTED);
        Booking cancelling = pending.paying().confirmed(payment).cancelling(CancellationReason.CUSTOMER);
        assertThat(typeOf(cancelling)).isEqualTo(BookingEventType.CANCEL_REQUESTED);
        assertThat(typeOf(cancelling.cancelled())).isEqualTo(BookingEventType.CANCELLED);
        assertThat(BookingStatus.values()).hasSize(7);
    }

    /** İptal olayları ödemeyi ve nedeni taşır (ADR-0094): saga iadeyi, inventory iade kuralını bunlardan bilir. */
    @Test
    void aCancellationCarriesThePaymentAndTheReason() {
        UUID payment = UUID.randomUUID();
        Booking cancelling = open(new HoldRef.Slot(EVENT, HOLD), "250", Contact.NONE)
                .paying()
                .confirmed(payment)
                .cancelling(CancellationReason.EVENT_CANCELLED);

        BookingEvent event = BookingEventMapper.toEvent(cancelling, UUID.randomUUID(), NOW);

        assertThat(event.getPaymentId()).isEqualTo(payment.toString());
        assertThat(event.getCancellation())
                .isEqualTo(com.reservation.events.booking.CancellationReason.EVENT_CANCELLED);
        assertThat(event.getVersion()).isEqualTo(4L);
        assertThat(BookingEventMapper.toEvent(
                                cancelling.kept(), UUID.randomUUID(), NOW, BookingEventType.CANCEL_REJECTED, null)
                        .getCancellation())
                .isNull();
    }

    /** Olay rezervasyonun sürümünü taşır (ADR-0082): okuma modeli son durumu bununla seçer. */
    @Test
    void theEventCarriesTheBookingsVersion() {
        Booking pending = open(new HoldRef.Slot(EVENT, HOLD), "250", Contact.NONE);
        Booking reopened = pending.paying().paymentFailed("card-declined");

        assertThat(BookingEventMapper.toEvent(pending, EVENT_ID, NOW).getVersion())
                .isEqualTo(1L);
        assertThat(BookingEventMapper.toEvent(reopened, EVENT_ID, NOW).getVersion())
                .isEqualTo(3L);
    }

    /** Ödeme isteği (ADR-0074): yöntem ve payment'ın anahtarı olayda; öbür olaylarda alan boş. */
    @Test
    void aPaymentRequestCarriesTheMethodAndTheKey() {
        Booking paying =
                open(new HoldRef.Slot(EVENT, HOLD), "250", Contact.NONE).paying();

        BookingEvent event = BookingEventMapper.toEvent(paying, EVENT_ID, NOW, new PaymentRequest("card", "key-1"));

        assertThat(event.getType()).isEqualTo(BookingEventType.PAYMENT_REQUESTED);
        assertThat(event.getPayment()).isEqualTo(new PaymentRequest("card", "key-1"));
        assertThat(BookingEventMapper.toEvent(paying, EVENT_ID, NOW).getPayment())
                .isNull();
    }

    /** E-postası yoksa alıcı boş (bildirim gitmez); dili yoksa varsayılan dil. */
    @Test
    void aMissingContactIsEmptyWithTheDefaultLocale() {
        BookingEvent event =
                BookingEventMapper.toEvent(open(new HoldRef.Slot(EVENT, HOLD), "250", Contact.NONE), EVENT_ID, NOW);

        assertThat(event.getRecipient().getEmail()).isNull();
        assertThat(event.getRecipient().getLocale()).isEqualTo("tr");
    }

    private static Object allocationOf(HoldRef hold) {
        return BookingEventMapper.toEvent(open(hold, "250", Contact.NONE), EVENT_ID, NOW)
                .getAllocation();
    }

    private static BookingEventType typeOf(Booking booking) {
        return BookingEventMapper.toEvent(booking, EVENT_ID, NOW).getType();
    }

    private static Booking open(HoldRef hold, String amount, Contact contact) {
        HoldQuote quote = new HoldQuote(
                hold.holdId(), CUSTOMER, PROVIDER, Money.of(new BigDecimal(amount), "TRY"), NOW.plusSeconds(600));
        return Booking.open(BookingId.newId(NOW.toEpochMilli()), CUSTOMER, contact, hold, quote, NOW);
    }
}
