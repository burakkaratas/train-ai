package com.reservation.booking.adapter.out.messaging;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.contract.ProducerMessagingContract;
import com.reservation.platform.contract.SentMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * booking'in olaylarının sözleşmelerinde üretici tarafı (ADR-0048, ADR-0072, ADR-0076, ADR-0082): notification, saga ve
 * reporting için
 * ({@code contracts/<tüketici>}). Tetik yayıncıyı ({@link OutboxBookingEvents}) gerçek eşlemesiyle
 * çağırır, broker yerine platformun outbox'ı yakalar ({@link SentMessages}); üretilen test yakalanan olayı sözleşmenin
 * gövdesine karşı sınar. Docker ve broker yok. Gövde olay kaydının alanları (Avro'nun iç alanları hariç).
 */
@SpringJUnitConfig(ProducerMessagingContract.class)
public abstract class BookingEventsBase {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");
    static final Instant NOW = Instant.parse("2026-12-21T10:00:00Z");

    @Autowired
    SentMessages sent;

    private OutboxBookingEvents events;

    @BeforeEach
    protected void publisher() {
        AvroEventTrust.install();
        sent.clear();
        events = new OutboxBookingEvents(sent.outbox());
    }

    public void bookingCreated() {
        var hold = new HoldRef.Slot(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000c1"),
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d1"));
        events.publish(
                open("0193f0a0-0000-7000-8000-0000000000b1", hold, "250", new Contact("john@reservation.test", "en")),
                NOW);
    }

    public void bookingExpired() {
        var hold = new HoldRef.Range(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000f1"),
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d2"));
        Booking open =
                open("0193f0a0-0000-7000-8000-0000000000b2", hold, "1200", new Contact("ayse@reservation.test", null));
        events.publish(open.expired(), NOW.plusSeconds(600));
    }

    /** Ödeme isteği (ADR-0076): adet tutmasının rezervasyonu, kartla; anahtar booking'in türettiği biçimde (UUID). */
    public void paymentRequested() {
        var hold = new HoldRef.Quantity(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000c3"),
                "FLOOR",
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d3"));
        Booking open =
                open("0193f0a0-0000-7000-8000-0000000000b3", hold, "480", new Contact("john@reservation.test", "en"));
        events.paymentRequested(open.paying(), "card", "0193f0a0-0000-3000-8000-0000000000e3", NOW.plusSeconds(60));
    }

    /** Okuma modeli için (ADR-0082): adet tutmasının rezervasyonu açıldı, sürüm 1. */
    public void bookingCreatedInASection() {
        var hold = new HoldRef.Quantity(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000c7"),
                "FLOOR",
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d7"));
        events.publish(open("0193f0a0-0000-7000-8000-0000000000b7", hold, "480", Contact.NONE), NOW);
    }

    /** Okuma modeli için (ADR-0082): aralık tutmasının rezervasyonu ödendi ve satıldı, sürüm 3. */
    public void bookingConfirmed() {
        var hold = new HoldRef.Range(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000f8"),
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d8"));
        Booking open = open("0193f0a0-0000-7000-8000-0000000000b8", hold, "1200", Contact.NONE);
        events.publish(open.paying().confirmed(UUID.randomUUID()), NOW.plusSeconds(120));
    }

    private static Booking open(String id, HoldRef hold, String amount, Contact contact) {
        HoldQuote quote = new HoldQuote(
                hold.holdId(), CUSTOMER, PROVIDER, Money.of(new BigDecimal(amount), "TRY"), NOW.plusSeconds(600));
        return Booking.open(new BookingId(UUID.fromString(id)), CUSTOMER, contact, hold, quote, NOW);
    }
}
