package com.reservation.booking.adapter.in.messaging;

import com.reservation.booking.application.port.in.CancellationOutcomes;
import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.events.saga.BookingCommand;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code booking.commands}'ın dinleyicisi (ADR-0076): ödemenin ve iptalin sonucunu saga söyler. Satıldıysa
 * {@code CONFIRMED} (CONFIRM), para alınamadıysa rezervasyon yeniden ödeme bekler (REOPEN, nedeniyle), satılamadı ve
 * para iade edildiyse {@code FAILED} (FAIL); satış geri alındı ve para iade edildiyse {@code CANCELLED} (CANCEL),
 * geri alma reddedildiyse rezervasyon onaylı kalır (KEEP, nedeniyle; ADR-0094).
 *
 * <p>Tekrar gelen komut zararsız: use case yalnızca sonucu bekleyen rezervasyonu değiştirir. Veritabanı hatası fırlar;
 * platformun hata işleyicisi yeniden dener, denemeler biterse {@code booking.commands.DLT}'ye yazar.
 */
@Component
class BookingCommandListener {

    static final String TOPIC = "booking.commands";

    private static final Logger LOG = LoggerFactory.getLogger(BookingCommandListener.class);

    private final PaymentOutcomes outcomes;
    private final CancellationOutcomes cancellations;

    BookingCommandListener(PaymentOutcomes outcomes, CancellationOutcomes cancellations) {
        this.outcomes = outcomes;
        this.cancellations = cancellations;
    }

    @KafkaListener(topics = TOPIC)
    void on(BookingCommand command) {
        BookingId booking = new BookingId(UUID.fromString(command.getBookingId()));
        switch (command.getType()) {
            case CONFIRM -> withPayment(command, paymentId -> outcomes.sold(booking, paymentId));
            case REOPEN -> {
                String reason = command.getReason();
                outcomes.paymentFailed(booking, reason == null ? Booking.PROVIDER_UNREACHABLE : reason);
            }
            case FAIL -> withPayment(command, paymentId -> outcomes.refunded(booking, paymentId));
            case CANCEL -> withPayment(command, paymentId -> cancellations.cancelled(booking, paymentId));
            case KEEP -> {
                String reason = command.getReason();
                if (reason == null) {
                    skipped(command, "Booking command without its reason, skipped");
                } else {
                    cancellations.kept(booking, reason);
                }
            }
            // Saga yeni bir komut ekledi: bu sürüm onu tanımıyor, şema evriminin beklenen hali.
            case UNKNOWN -> skipped(command, "Booking command not known, skipped");
        }
    }

    private static void withPayment(BookingCommand command, Consumer<UUID> outcome) {
        @Nullable String paymentId = command.getPaymentId();
        if (paymentId == null) {
            skipped(command, "Booking command without its payment, skipped");
            return;
        }
        outcome.accept(UUID.fromString(paymentId));
    }

    private static void skipped(BookingCommand command, String message) {
        LOG.atWarn()
                .addKeyValue("event.id", command.getEventId())
                .addKeyValue("booking.command.type", command.getType().name())
                .log(message);
    }
}
