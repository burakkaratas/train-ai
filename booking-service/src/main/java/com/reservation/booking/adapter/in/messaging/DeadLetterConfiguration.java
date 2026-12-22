package com.reservation.booking.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * booking'in tükettiği topic'lerin DLT'leri (ADR-0072, ADR-0074): tüketici tanımlar. {@code payment.events}'i ve
 * {@code inventory.events}'i üreticileri tanımlar; topic yoksa dinleyici bekler, açılınca okumaya başlar.
 */
@Configuration(proxyBeanMethods = false)
class DeadLetterConfiguration {

    @Bean
    NewTopic paymentEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(PaymentEventListener.TOPIC);
    }

    @Bean
    NewTopic inventoryEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(SaleEventListener.TOPIC);
    }
}
