package com.reservation.notification.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * notification'ın DLT'si (ADR-0072): tüketici tanımlar. {@code booking.events}'i üreticisi (booking) tanımlar; topic
 * yoksa dinleyici bekler, açılınca okumaya başlar.
 */
@Configuration(proxyBeanMethods = false)
class MessagingConfiguration {

    @Bean
    NewTopic bookingEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(BookingEventListener.TOPIC);
    }
}
