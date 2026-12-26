package com.reservation.booking;

import com.reservation.events.saga.BookingCommand;
import com.reservation.events.saga.BookingCommandType;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.admin.NewTopic;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Saga'nın booking'e komutları (ADR-0076), testten: orkestrasyonda booking'in ödemenin sonucunu öğrendiği tek yol.
 * Topic'i üreticisi (saga) açar; burada test açar.
 */
@TestConfiguration(proxyBeanMethods = false)
class SagaCommands {

    static final String BOOKING_COMMANDS = "booking.commands";

    @Bean
    NewTopic bookingCommandsForTest() {
        return TopicBuilder.name(BOOKING_COMMANDS).partitions(3).build();
    }

    @Bean
    Sender sagaCommandSender(KafkaTemplate<String, Object> kafka) {
        return new Sender(kafka);
    }

    /** Komutları saga'nın anahtarıyla (rezervasyonun kimliği) gönderir. */
    static final class Sender {

        private final KafkaTemplate<String, Object> kafka;

        Sender(KafkaTemplate<String, Object> kafka) {
            this.kafka = kafka;
        }

        void confirm(String booking, UUID payment) {
            send(booking, BookingCommandType.CONFIRM, payment, null);
        }

        void reopen(String booking, @Nullable String reason) {
            send(booking, BookingCommandType.REOPEN, null, reason);
        }

        void fail(String booking, UUID payment) {
            send(booking, BookingCommandType.FAIL, payment, null);
        }

        /** İptal saga'sı (ADR-0094): geri alındı ve iade edildi. */
        void cancel(String booking, UUID payment) {
            send(booking, BookingCommandType.CANCEL, payment, null);
        }

        /** İptal saga'sı: geri alma reddedildi, rezervasyon onaylı kalır. */
        void keep(String booking, String reason) {
            send(booking, BookingCommandType.KEEP, null, reason);
        }

        private void send(String booking, BookingCommandType type, @Nullable UUID payment, @Nullable String reason) {
            BookingCommand command = BookingCommand.newBuilder()
                    .setEventId(UUID.randomUUID().toString())
                    .setType(type)
                    .setIssuedAt(Instant.now())
                    .setSagaId(UUID.randomUUID().toString())
                    .setBookingId(booking)
                    .setPaymentId(payment == null ? null : payment.toString())
                    .setReason(reason)
                    .build();
            try {
                kafka.send(BOOKING_COMMANDS, booking, command).get(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            } catch (ExecutionException | TimeoutException e) {
                throw new IllegalStateException("Komut gönderilemedi: " + type, e);
            }
        }
    }
}
