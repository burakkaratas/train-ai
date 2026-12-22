package com.reservation.notification.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.notification.application.port.in.Notifications;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code booking.events}'in dinleyicisi (ADR-0072). Olay okunamazsa (şemaya uymuyor, bozuk) platformun hata işleyicisi
 * onu beklemeden {@code booking.events.DLT}'ye yazar; bildirim gönderilemezse (SMTP) aynı olay üstel beklemeyle yeniden
 * denenir, denemeler biterse DLT'ye. Bildirimi olmayan tür ({@code PAYMENT_REQUESTED}, ADR-0074) ve tanınmayan tür
 * ({@code UNKNOWN}: booking yeni bir tür ekledi, bu sürüm bilmiyor) atlanır: hata değil, şema evriminin beklenen hali.
 */
@Component
class BookingEventListener {

    static final String TOPIC = "booking.events";

    private static final Logger LOG = LoggerFactory.getLogger(BookingEventListener.class);

    private final Notifications notifications;

    BookingEventListener(Notifications notifications) {
        this.notifications = notifications;
    }

    @KafkaListener(topics = TOPIC)
    void on(BookingEvent event) {
        BookingEventMapper.toNotice(event)
                .ifPresentOrElse(
                        notifications::notify,
                        () -> LogEvents.event(LOG.atInfo(), "notification.skip", EventOutcome.SUCCESS)
                                .addKeyValue("event.id", event.getEventId())
                                .addKeyValue(
                                        "booking.event.type", event.getType().name())
                                .log("Booking event type without a notice, skipped"));
    }
}
