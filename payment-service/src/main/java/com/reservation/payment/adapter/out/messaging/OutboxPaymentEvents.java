package com.reservation.payment.adapter.out.messaging;

import com.reservation.payment.application.port.out.PaymentEvents;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.outbox.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Ödeme olayları {@code payment.events}'e (ADR-0074), outbox üzerinden (ADR-0075). Anahtar rezervasyonun kimliği: aynı
 * rezervasyonun ödeme olayları aynı bölüme düşer, tüketici sırayla okur (alındı, sonra iade edildi).
 *
 * <p>Olay ödemenin durumunu yazan işlemin içinde {@code outbox_event}'e yazılır; platformun yayınlayıcısı commit'ten
 * sonra gönderir. Sürmekte olan ödemenin ({@code PENDING}) olayı yok: sonucu bilinmiyor.
 */
@Component
class OutboxPaymentEvents implements PaymentEvents {

    static final String TOPIC = "payment.events";

    private final Outbox outbox;

    OutboxPaymentEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    @Override
    public void publish(Payment payment, Instant occurredAt) {
        if (payment.status() == PaymentStatus.PENDING) {
            return;
        }
        var event = PaymentEventMapper.toEvent(payment, UUID.randomUUID(), occurredAt);
        outbox.add(TOPIC, event.getBookingId(), event);
    }
}
