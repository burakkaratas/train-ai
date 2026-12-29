package com.reservation.membership.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** membership'in tükettiği topic'in DLT'si (ADR-0072): tüketici tanımlar. Topic'i üreticisi (payment) açar. */
@Configuration(proxyBeanMethods = false)
class DeadLetterConfiguration {

    @Bean
    NewTopic membershipPaymentEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(MembershipPaymentEventListener.TOPIC);
    }
}
