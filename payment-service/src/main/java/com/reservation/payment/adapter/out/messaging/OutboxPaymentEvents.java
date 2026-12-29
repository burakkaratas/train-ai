package com.reservation.payment.adapter.out.messaging;

import com.reservation.payment.application.port.out.PaymentEvents;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.platform.outbox.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Ödeme olayları konusunun topic'ine (ADR-0074, ADR-0104), outbox üzerinden (ADR-0075): rezervasyonunki
 * {@code payment.events}, üyelik döneminki {@code membership-payment.events}. Anahtar rezervasyonun ya da üyeliğin
 * kimliği: aynı konunun olayları aynı bölüme düşer, tüketici sırayla okur (alındı, sonra iade edildi).
 *
 * <p>Olay ödemenin durumunu yazan işlemin içinde {@code outbox_event}'e yazılır; platformun yayınlayıcısı commit'ten
 * sonra gönderir. Sürmekte olan ödemenin ({@code PENDING}) olayı yok: sonucu bilinmiyor.
 */
@Component
class OutboxPaymentEvents implements PaymentEvents {

    static final String TOPIC = "payment.events";
    static final String MEMBERSHIP_TOPIC = "membership-payment.events";

    private final Outbox outbox;

    OutboxPaymentEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    @Override
    public void publish(Payment payment, Instant occurredAt) {
        if (payment.status() == PaymentStatus.PENDING) {
            return;
        }
        UUID eventId = UUID.randomUUID();
        switch (payment.subject()) {
            case PaymentSubject.Booking booking -> {
                var event = PaymentEventMapper.toEvent(payment, booking, eventId, occurredAt);
                outbox.add(TOPIC, event.getBookingId(), event);
            }
            case PaymentSubject.MembershipPeriod period -> {
                var event = PaymentEventMapper.toEvent(payment, period, eventId, occurredAt);
                outbox.add(MEMBERSHIP_TOPIC, event.getMembershipId(), event);
            }
        }
    }
}
