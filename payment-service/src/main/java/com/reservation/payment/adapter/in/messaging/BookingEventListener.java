package com.reservation.payment.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.PaymentRequest;
import com.reservation.payment.application.port.in.PaymentRequests;
import com.reservation.payment.domain.Money;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code booking.events}'in dinleyicisi (ADR-0074): müşteri ödemeyi istediyse ({@code PAYMENT_REQUESTED}) para alınır.
 * Rezervasyonun öbür olayları payment'ı ilgilendirmez, atlanır.
 *
 * <p>Tekrar gelen istek parayı yeniden almaz (isteğin anahtarı). Veritabanı hatası fırlar; platformun hata işleyicisi
 * olayı yeniden dener, denemeler biterse {@code booking.events.DLT}'ye yazar.
 */
@Component
class BookingEventListener {

    static final String TOPIC = "booking.events";

    private static final Logger LOG = LoggerFactory.getLogger(BookingEventListener.class);

    private final PaymentRequests requests;

    BookingEventListener(PaymentRequests requests) {
        this.requests = requests;
    }

    @KafkaListener(topics = TOPIC)
    void on(BookingEvent event) {
        PaymentRequest payment = event.getPayment();
        if (event.getType() != BookingEventType.PAYMENT_REQUESTED || payment == null) {
            LOG.atDebug()
                    .addKeyValue("event.id", event.getEventId())
                    .addKeyValue("booking.event.type", event.getType().name())
                    .log("Booking event not for payment, skipped");
            return;
        }
        requests.request(
                UUID.fromString(event.getBookingId()),
                UUID.fromString(event.getCustomerId()),
                UUID.fromString(event.getProviderId()),
                Money.of(event.getPrice().getAmount(), event.getPrice().getCurrency()),
                payment.getMethod(),
                payment.getRequestKey());
    }
}
