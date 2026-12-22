package com.reservation.booking.adapter.in.messaging;

import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.domain.BookingId;
import com.reservation.events.inventory.SaleEvent;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code inventory.events}'in dinleyicisi (ADR-0074): tutma satıldıysa rezervasyon {@code CONFIRMED}. Satılamadıysa
 * booking bekler: parayı payment iade eder, sonucu {@code payment.events}'ten ({@code REFUNDED}) gelir.
 *
 * <p>Tekrar gelen olay zararsız (use case koşullu yazar). Veritabanı hatası fırlar: yeniden deneme, sonra
 * {@code inventory.events.DLT}.
 */
@Component
class SaleEventListener {

    static final String TOPIC = "inventory.events";

    private static final Logger LOG = LoggerFactory.getLogger(SaleEventListener.class);

    private final PaymentOutcomes outcomes;

    SaleEventListener(PaymentOutcomes outcomes) {
        this.outcomes = outcomes;
    }

    @KafkaListener(topics = TOPIC)
    void on(SaleEvent event) {
        switch (event.getType()) {
            case SOLD ->
                outcomes.sold(
                        new BookingId(UUID.fromString(event.getBookingId())), UUID.fromString(event.getPaymentId()));
            // İadeyi payment yapar; tanınmayan tür atlanır.
            case REJECTED, UNKNOWN ->
                LOG.atDebug()
                        .addKeyValue("event.id", event.getEventId())
                        .addKeyValue("sale.event.type", event.getType().name())
                        .log("Sale event not for booking, skipped");
        }
    }
}
