package com.reservation.reporting.adapter.in.messaging;

import com.reservation.platform.messaging.ReservationTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Okuma modelinin tüketicisi (ADR-0082): DLT'ler ve yazma hatasının yeniden denenmesi.
 *
 * <ul>
 *   <li>DLT'leri tüketici tanımlar ({@code booking.events.DLT} notification ile ortak; topic zaten varsa dokunulmaz).
 *   <li>Yazma hatası (ClickHouse kapalı, zaman aşımı) partiyi <b>bitmeyen</b> üstel beklemeyle yeniden dener: 0,5 s'den
 *       30 s'ye. Platformun hata işleyicisi denemeler bitince kaydı DLT'ye yazar; okuma modeli için bu, ClickHouse'un
 *       birkaç saniyelik kesintisinde olayları DLT'ye boşaltmak olurdu. Beklerken tüketici duraklatılır ama
 *       {@code poll} sürer, gruptan atılmaz; ClickHouse dönünce parti yazılır, gecikme kapanır. Bozuk kayıt bu yola
 *       hiç girmez ({@link EventBatch}).
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class MessagingConfiguration {

    static final long INITIAL_INTERVAL_MILLIS = 500;
    static final double MULTIPLIER = 2;
    static final long MAX_INTERVAL_MILLIS = 30_000;

    @Bean
    NewTopic bookingEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(BookingEventListener.TOPIC);
    }

    @Bean
    NewTopic paymentEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(PaymentEventListener.TOPIC);
    }

    @Bean
    NewTopic inventoryEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(SaleEventListener.TOPIC);
    }

    @Bean
    NewTopic inventoryCatalogDeadLetterTopic() {
        return ReservationTopics.deadLetter(CatalogEventListener.TOPIC);
    }

    @Bean
    NewTopic membershipEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(MembershipEventListener.TOPIC);
    }

    @Bean
    NewTopic membershipPaymentEventsDeadLetterTopic() {
        return ReservationTopics.deadLetter(MembershipPaymentEventListener.TOPIC);
    }

    /** Platformun hata işleyicisinin yerine ({@code @ConditionalOnMissingBean}); kurtarıcı aynı. */
    @Bean
    DefaultErrorHandler readModelErrorHandler(DeadLetterPublishingRecoverer deadLetters) {
        ExponentialBackOff backOff = new ExponentialBackOff(INITIAL_INTERVAL_MILLIS, MULTIPLIER);
        backOff.setMaxInterval(MAX_INTERVAL_MILLIS);
        return new DefaultErrorHandler(deadLetters, backOff);
    }
}
