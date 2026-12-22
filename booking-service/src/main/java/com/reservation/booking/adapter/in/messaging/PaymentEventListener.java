package com.reservation.booking.adapter.in.messaging;

import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.events.payment.PaymentEvent;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code payment.events}'in dinleyicisi (ADR-0074). Para alınamadıysa (ret, sağlayıcıya ulaşılamadı) rezervasyon
 * yeniden ödeme bekler; para iade edildiyse (inventory satamadı) {@code FAILED}. Para alındı ({@code CAPTURED}) booking'i
 * ilgilendirmez: satışı inventory yapar, sonucu {@code inventory.events}'ten gelir.
 *
 * <p>Tekrar gelen olay zararsız: use case yalnızca sonucu bekleyen rezervasyonu değiştirir. Veritabanı hatası fırlar;
 * platformun hata işleyicisi olayı yeniden dener, denemeler biterse {@code payment.events.DLT}'ye yazar.
 */
@Component
class PaymentEventListener {

    static final String TOPIC = "payment.events";

    private static final Logger LOG = LoggerFactory.getLogger(PaymentEventListener.class);

    private final PaymentOutcomes outcomes;

    PaymentEventListener(PaymentOutcomes outcomes) {
        this.outcomes = outcomes;
    }

    @KafkaListener(topics = TOPIC)
    void on(PaymentEvent event) {
        BookingId booking = new BookingId(UUID.fromString(event.getBookingId()));
        switch (event.getType()) {
            case DECLINED -> {
                String reason = event.getDeclineReason();
                outcomes.paymentFailed(booking, reason == null ? "declined" : reason);
            }
            case FAILED -> outcomes.paymentFailed(booking, Booking.PROVIDER_UNREACHABLE);
            case REFUNDED -> outcomes.refunded(booking, UUID.fromString(event.getPaymentId()));
            // Satışı inventory yapar; tanınmayan tür (payment yeni bir tür ekledi) atlanır: şema evriminin beklenen
            // hali.
            case CAPTURED, UNKNOWN ->
                LOG.atDebug()
                        .addKeyValue("event.id", event.getEventId())
                        .addKeyValue("payment.event.type", event.getType().name())
                        .log("Payment event not for booking, skipped");
        }
    }
}
