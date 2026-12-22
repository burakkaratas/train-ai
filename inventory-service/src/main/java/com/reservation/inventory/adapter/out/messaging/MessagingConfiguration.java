package com.reservation.inventory.adapter.out.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** inventory'nin topic'i (ADR-0074): üretici tanımlar, Spring Kafka açılışta yoksa açar. */
@Configuration(proxyBeanMethods = false)
class MessagingConfiguration {

    @Bean
    NewTopic inventoryEventsTopic() {
        return ReservationTopics.topic(OutboxSaleEvents.TOPIC);
    }
}
