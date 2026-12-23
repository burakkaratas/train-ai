package com.reservation.payment.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * payment'ın tükettiği topic'in DLT'si (ADR-0072, ADR-0076): tüketici tanımlar. {@code payment.commands}'ı üreticisi
 * (saga) tanımlar; topic yoksa dinleyici bekler, açılınca okumaya başlar.
 */
@Configuration(proxyBeanMethods = false)
class DeadLetterConfiguration {

    @Bean
    NewTopic paymentCommandsDeadLetterTopic() {
        return ReservationTopics.deadLetter(PaymentCommandListener.TOPIC);
    }
}
