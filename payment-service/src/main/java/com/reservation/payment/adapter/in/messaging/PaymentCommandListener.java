package com.reservation.payment.adapter.in.messaging;

import com.reservation.events.saga.Charge;
import com.reservation.events.saga.PaymentCommand;
import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.application.port.in.PaymentRequests;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.platform.error.BusinessException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code payment.commands}'ın dinleyicisi (ADR-0076): saga parayı aldırır (CHARGE) ya da geri verdirir (REFUND).
 * Sonuç {@code payment.events}'e yazılır; saga onu bekler.
 *
 * <p>İkisi de tekrarlanabilir: aynı anahtarla gelen CHARGE ikinci ödemeyi açmaz, sonuçlanmışsa sonucu yeniden yayınlar;
 * iade edilmiş ödemenin iadesi sonucu yeniden yayınlar. Saga süresi geçen komutu yeniden gönderir. Veritabanı hatası
 * fırlar; platformun hata işleyicisi yeniden dener, denemeler biterse {@code payment.commands.DLT}'ye yazar.
 */
@Component
class PaymentCommandListener {

    static final String TOPIC = "payment.commands";

    private static final Logger LOG = LoggerFactory.getLogger(PaymentCommandListener.class);

    private final PaymentRequests requests;
    private final PaymentCommands payments;

    PaymentCommandListener(PaymentRequests requests, PaymentCommands payments) {
        this.requests = requests;
        this.payments = payments;
    }

    @KafkaListener(topics = TOPIC)
    void on(PaymentCommand command) {
        switch (command.getType()) {
            case CHARGE -> charge(command, command.getCharge());
            case REFUND -> refund(command, command.getPaymentId());
            // Saga yeni bir komut ekledi: bu sürüm onu tanımıyor, şema evriminin beklenen hali.
            case UNKNOWN -> skipped(command, "Payment command not known, skipped");
        }
    }

    private void charge(PaymentCommand command, @Nullable Charge charge) {
        if (charge == null) {
            skipped(command, "Charge command without its charge, skipped");
            return;
        }
        requests.request(
                new PaymentSubject.Booking(UUID.fromString(command.getBookingId())),
                UUID.fromString(charge.getCustomerId()),
                UUID.fromString(charge.getProviderId()),
                Money.of(charge.getAmount().getAmount(), charge.getAmount().getCurrency()),
                charge.getMethod(),
                charge.getRequestKey());
    }

    private void refund(PaymentCommand command, @Nullable String paymentId) {
        if (paymentId == null) {
            skipped(command, "Refund command without its payment, skipped");
            return;
        }
        try {
            payments.refund(new PaymentId(UUID.fromString(paymentId)));
        } catch (BusinessException notRefundable) {
            LOG.atWarn()
                    .addKeyValue("event.action", "payment.refund")
                    .addKeyValue("booking.id", command.getBookingId())
                    .addKeyValue("payment.id", paymentId)
                    .addKeyValue("error.code", notRefundable.code())
                    .log("Refund command not applied, the payment is not refundable");
        }
    }

    private static void skipped(PaymentCommand command, String message) {
        LOG.atWarn()
                .addKeyValue("event.id", command.getEventId())
                .addKeyValue("payment.command.type", command.getType().name())
                .log(message);
    }
}
