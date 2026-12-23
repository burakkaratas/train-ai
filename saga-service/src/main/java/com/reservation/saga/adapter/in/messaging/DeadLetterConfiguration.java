package com.reservation.saga.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * saga'nın tükettiği topic'lerin DLT'leri (ADR-0072): tüketici tanımlar. Topic'leri üreticileri açar; topic yoksa
 * dinleyici bekler, açılınca okumaya başlar.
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

    @Bean
    NewTopic inventoryEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(SaleEventListener.TOPIC);
    }
}
