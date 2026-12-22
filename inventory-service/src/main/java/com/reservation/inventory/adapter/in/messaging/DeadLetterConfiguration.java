package com.reservation.inventory.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * inventory'nin tükettiği topic'lerin DLT'leri (ADR-0072, ADR-0074): tüketici tanımlar. {@code booking.events}'i ve
 * {@code payment.events}'i üreticileri tanımlar; topic yoksa dinleyici bekler, açılınca okumaya başlar.
 */
@Configuration(proxyBeanMethods = false)
class DeadLetterConfiguration {

    @Bean
    NewTopic bookingEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(BookingEventListener.TOPIC);
    }

    @Bean
    NewTopic paymentEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(PaymentEventListener.TOPIC);
    }
}
