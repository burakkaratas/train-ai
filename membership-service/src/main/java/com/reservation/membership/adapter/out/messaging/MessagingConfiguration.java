package com.reservation.membership.adapter.out.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** membership'in topic'leri (ADR-0104): üretici tanımlar, Spring Kafka açılışta yoksa açar. */
@Configuration(proxyBeanMethods = false)
class MessagingConfiguration {

    /** Sıkıştırılmış: topic baştan okununca her üyeliğin son hâli bulunur, kopya yeniden kurulabilir (ADR-0101). */
    @Bean
    NewTopic membershipEventsTopic() {
        return ReservationTopics.compacted(OutboxMembershipMessages.EVENTS);
    }

    /** Alıcının e-postasını taşır: sıkıştırılmaz, Kafka'nın saklama süresi dolunca silinir (ADR-0106). */
    @Bean
    NewTopic membershipNoticesTopic() {
        return ReservationTopics.topic(OutboxMembershipMessages.NOTICES);
    }

    @Bean
    NewTopic membershipPaymentCommandsTopic() {
        return ReservationTopics.topic(OutboxMembershipMessages.PAYMENT_COMMANDS);
    }
}
