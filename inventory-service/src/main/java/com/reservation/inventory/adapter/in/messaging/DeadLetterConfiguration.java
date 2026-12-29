package com.reservation.inventory.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * inventory'nin tükettiği topic'in DLT'si (ADR-0072, ADR-0076): tüketici tanımlar. {@code inventory.commands}'ı üreticisi
 * (saga) tanımlar; topic yoksa dinleyici bekler, açılınca okumaya başlar.
 */
@Configuration(proxyBeanMethods = false)
class DeadLetterConfiguration {

    @Bean
    NewTopic inventoryCommandsDeadLetterTopic() {
        return ReservationTopics.deadLetter(InventoryCommandListener.TOPIC);
    }

    @Bean
    NewTopic membershipEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(MembershipEventListener.TOPIC);
    }
}
