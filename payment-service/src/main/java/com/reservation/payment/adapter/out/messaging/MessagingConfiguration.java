package com.reservation.payment.adapter.out.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** payment'ın topic'leri (ADR-0074, ADR-0104): üretici tanımlar, Spring Kafka açılışta yoksa açar. */
@Configuration(proxyBeanMethods = false)
class MessagingConfiguration {

    @Bean
    NewTopic paymentEventsTopic() {
        return ReservationTopics.topic(OutboxPaymentEvents.TOPIC);
    }

    @Bean
    NewTopic membershipPaymentEventsTopic() {
        return ReservationTopics.topic(OutboxPaymentEvents.MEMBERSHIP_TOPIC);
    }
}
