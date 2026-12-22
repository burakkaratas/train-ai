package com.reservation.inventory.adapter.in.messaging;

import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.inventory.application.port.in.BookingSales;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code payment.events}'in dinleyicisi (ADR-0074): para alındıysa ({@code CAPTURED}) rezervasyonun tutması satılır.
 * Öbür türler inventory'yi ilgilendirmez, atlanır.
 *
 * <p>Arıza (ayırma henüz bilinmiyor, Redis, veritabanı) fırlar: platformun hata işleyicisi olayı yeniden dener, denemeler
 * biterse {@code payment.events.DLT}'ye yazar. Satış onayı tekrarlanabilir: tekrar gelen olay aynı satışı yayınlar.
 */
@Component
class PaymentEventListener {

    static final String TOPIC = "payment.events";

    private final BookingSales sales;

    PaymentEventListener(BookingSales sales) {
        this.sales = sales;
    }

    @KafkaListener(topics = TOPIC)
    void on(PaymentEvent event) {
        if (event.getType() == PaymentEventType.CAPTURED) {
            sales.paid(UUID.fromString(event.getBookingId()), UUID.fromString(event.getPaymentId()));
        }
    }
}
