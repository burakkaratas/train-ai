package com.reservation.booking.adapter.out.messaging;

import com.reservation.booking.application.port.out.BookingEvents;
import com.reservation.booking.domain.Booking;
import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.platform.outbox.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Rezervasyon olayları {@code booking.events}'e (ADR-0072), outbox üzerinden (ADR-0075). Anahtar rezervasyonun kimliği:
 * aynı rezervasyonun olayları aynı bölüme düşer, tüketici sırayla okur (açıldı, ödeme istendi, ödendi).
 *
 * <p>Olay rezervasyonu yazan işlemin içinde {@code outbox_event}'e yazılır; işlem yoksa {@link Outbox} reddeder.
 * Platformun yayınlayıcısı commit'ten sonra gönderir: broker kapalıyken istek beklemez, olay kaybolmaz, broker dönünce
 * gider.
 */
@Component
class OutboxBookingEvents implements BookingEvents {

    static final String TOPIC = "booking.events";

    private static final Logger LOG = LoggerFactory.getLogger(OutboxBookingEvents.class);

    private final Outbox outbox;

    OutboxBookingEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    @Override
    public void publish(Booking booking, Instant occurredAt) {
        add(BookingEventMapper.toEvent(booking, UUID.randomUUID(), occurredAt));
    }

    @Override
    public void paymentRequested(Booking booking, String method, String requestKey, Instant occurredAt) {
        add(BookingEventMapper.toEvent(booking, UUID.randomUUID(), occurredAt, new PaymentRequest(method, requestKey)));
    }

    @Override
    public void cancellationRejected(Booking booking, String reason, Instant occurredAt) {
        // Ret nedeni olayda yok: müşteriye bildirimin metni yeter, neden logda ve saga'nın günlüğünde.
        LOG.atInfo()
                .addKeyValue("event.action", "booking.cancellation.rejected")
                .addKeyValue("booking.id", booking.id().value())
                .addKeyValue("booking.cancellation.rejection", reason)
                .log("Cancellation rejected, booking stays confirmed");
        add(BookingEventMapper.toEvent(booking, UUID.randomUUID(), occurredAt, BookingEventType.CANCEL_REJECTED, null));
    }

    private void add(BookingEvent event) {
        outbox.add(TOPIC, event.getBookingId(), event);
    }
}
