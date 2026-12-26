package com.reservation.booking.adapter.out.messaging;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.CancellationReason;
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
 * booking'in olaylarının sözleşmelerinde üretici tarafı (ADR-0048, ADR-0072, ADR-0076, ADR-0082, ADR-0094): notification, saga ve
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

    /** İptal isteği (ADR-0094): onaylı aralık rezervasyonunu müşteri iptal etti; sürüm 4, ödemesi ve nedeniyle. */
    public void cancelRequested() {
        Booking confirmed = confirmedRange("0193f0a0-0000-7000-8000-0000000000b8", "98", Contact.NONE);
        events.publish(confirmed.cancelling(CancellationReason.CUSTOMER), NOW.plusSeconds(180));
    }

    /** İptal edildi (ADR-0094): sağlayıcı etkinliği iptal etti, para iade edildi; sürüm 5. notification ve reporting için. */
    public void bookingCancelled() {
        var hold = new HoldRef.Slot(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000c9"),
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d9"));
        Booking open =
                open("0193f0a0-0000-7000-8000-0000000000b9", hold, "250", new Contact("ayse@reservation.test", "tr"));
        Booking cancelling = open.paying()
                .confirmed(UUID.fromString("0193f0a0-0000-7000-8000-000000000099"))
                .cancelling(CancellationReason.EVENT_CANCELLED);
        events.publish(cancelling.cancelled(), NOW.plusSeconds(300));
    }

    /** İptal reddedildi (ADR-0094): aralık başlamış, rezervasyon onaylı kaldı; sürüm 5, ret nedeni olayda yok. */
    public void bookingCancelRejected() {
        Booking confirmed = confirmedRange(
                "0193f0a0-0000-7000-8000-0000000000b8", "98", new Contact("john@reservation.test", "en"));
        events.cancellationRejected(
                confirmed.cancelling(CancellationReason.CUSTOMER).kept(), "INV-BUS-0021", NOW.plusSeconds(240));
    }

    /** f1 kaynağındaki aralık rezervasyonu ödendi ve satıldı (sürüm 3), ödemesi {@code 9x}. */
    private static Booking confirmedRange(String id, String payment, Contact contact) {
        var hold = new HoldRef.Range(
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000f1"),
                UUID.fromString("0193f0a0-0000-7000-8000-0000000000d8"));
        return open(id, hold, "1200", contact)
                .paying()
                .confirmed(UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + payment));
    }

    private static Booking open(String id, HoldRef hold, String amount, Contact contact) {
        HoldQuote quote = new HoldQuote(
                hold.holdId(), CUSTOMER, PROVIDER, Money.of(new BigDecimal(amount), "TRY"), NOW.plusSeconds(600));
        return Booking.open(new BookingId(UUID.fromString(id)), CUSTOMER, contact, hold, quote, NOW);
    }
}
