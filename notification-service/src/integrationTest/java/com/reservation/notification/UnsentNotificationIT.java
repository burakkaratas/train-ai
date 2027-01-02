package com.reservation.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.platform.test.ReservationKeycloak;
import java.time.Duration;
import java.time.Instant;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Gönderilemeyen bildirim (ADR-0072): SMTP'ye ulaşılamıyor (kapalı port). Olay üstel beklemeyle yeniden denenir,
 * denemeler bitince DLT'ye yazılır; kaybolmaz. DLT kaydında hatanın nedeni (SMTP) ve asıl topic başlıklarda.
 */
@SpringBootTest(
        properties = {
            "spring.mail.host=localhost",
            // Dinlenmeyen port: bağlantı hemen reddedilir.
            "spring.mail.port=1",
            "reservation.kafka.retry.attempts=2",
            "reservation.kafka.retry.initial-interval=200ms",
            "reservation.kafka.retry.max-interval=400ms"
        })
class UnsentNotificationIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {
        @Bean
        NewTopic bookingEventsForTest() {
            return TopicBuilder.name(BookingNotificationIT.TOPIC).partitions(3).build();
        }
    }

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerAdminApi(registry);
    }

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @Test
    void afterTheRetriesTheEventGoesToTheDeadLetterTopic() throws Exception {
        BookingEvent event =
                BookingNotificationIT.event(BookingEventType.CREATED, BookingNotificationIT.customer("ada"));
        Instant sent = Instant.now();

        kafka.send(BookingNotificationIT.TOPIC, event.getBookingId(), event).get();

        ConsumerRecord<String, byte[]> dead = BookingNotificationIT.deadLetter(event.getBookingId());
        assertThat(BookingNotificationIT.header(dead, "kafka_dlt-exception-cause-fqcn"))
                .isEqualTo("org.springframework.mail.MailSendException");
        assertThat(BookingNotificationIT.header(dead, "kafka_dlt-original-topic"))
                .isEqualTo(BookingNotificationIT.TOPIC);
        // İlk deneme ve iki yeniden deneme: en az 200 + 400 ms bekleme.
        assertThat(Duration.between(sent, Instant.ofEpochMilli(dead.timestamp())))
                .isGreaterThan(Duration.ofMillis(600));
    }
}
