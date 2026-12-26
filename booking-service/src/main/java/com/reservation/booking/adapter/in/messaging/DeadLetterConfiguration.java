package com.reservation.booking.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * booking'in tükettiği topic'lerin DLT'leri (ADR-0072, ADR-0076, ADR-0094): tüketici tanımlar. {@code booking.commands}'ı
 * üreticisi (saga), {@code inventory.catalog}'u inventory tanımlar; topic yoksa dinleyici bekler, açılınca okumaya
 * başlar. Kataloğun DLT'sini reporting de tanımlar: aynı topic, ikinci tanım bir şey değiştirmez.
 */
@Configuration(proxyBeanMethods = false)
class DeadLetterConfiguration {

    @Bean
    NewTopic bookingCommandsDeadLetterTopic() {
        return ReservationTopics.deadLetter(BookingCommandListener.TOPIC);
    }

    @Bean
    NewTopic catalogDeadLetterTopic() {
        return ReservationTopics.deadLetter(CatalogEventListener.TOPIC);
    }
}
