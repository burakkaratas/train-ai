package com.reservation.booking.adapter.out.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** booking'in topic'i (ADR-0072): üretici tanımlar, Spring Kafka açılışta yoksa açar. */
@Configuration(proxyBeanMethods = false)
class MessagingConfiguration {

    @Bean
    NewTopic bookingEventsTopic() {
        return ReservationTopics.topic(OutboxBookingEvents.TOPIC);
    }
}
