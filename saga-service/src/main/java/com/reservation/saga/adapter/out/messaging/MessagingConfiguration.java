package com.reservation.saga.adapter.out.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** saga'nın komut topic'leri (ADR-0076): üretici tanımlar, Spring Kafka açılışta yoksa açar. */
@Configuration(proxyBeanMethods = false)
class MessagingConfiguration {

    @Bean
    NewTopic paymentCommandsTopic() {
        return ReservationTopics.topic(SagaCommandMapper.PAYMENT_TOPIC);
    }

    @Bean
    NewTopic inventoryCommandsTopic() {
        return ReservationTopics.topic(SagaCommandMapper.INVENTORY_TOPIC);
    }

    @Bean
    NewTopic bookingCommandsTopic() {
        return ReservationTopics.topic(SagaCommandMapper.BOOKING_TOPIC);
    }
}
