package com.reservation.payment.adapter.in.messaging;

import com.reservation.events.membership.MembershipPaymentCommand;
import com.reservation.payment.application.port.in.PaymentRequests;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.PaymentSubject;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code membership-payment.commands}'ın dinleyicisi (ADR-0104): membership üyeliğin bir döneminin ücretini aldırır. Sonuç
 * {@code membership-payment.events}'e yazılır. {@link PaymentCommandListener} gibi tekrarlanabilir: aynı anahtar ikinci kez
 * para almaz, sonucu yeniden yayınlar.
 */
@Component
class MembershipPaymentCommandListener {

    static final String TOPIC = "membership-payment.commands";

    private static final Logger LOG = LoggerFactory.getLogger(MembershipPaymentCommandListener.class);

    private final PaymentRequests requests;

    MembershipPaymentCommandListener(PaymentRequests requests) {
        this.requests = requests;
    }

    @KafkaListener(topics = TOPIC)
    void on(MembershipPaymentCommand command) {
        switch (command.getType()) {
            case CHARGE ->
                requests.request(
                        new PaymentSubject.MembershipPeriod(
                                UUID.fromString(command.getMembershipId()), command.getPeriod()),
                        UUID.fromString(command.getCustomerId()),
                        UUID.fromString(command.getProviderId()),
                        Money.of(
                                command.getAmount().getAmount(),
                                command.getAmount().getCurrency()),
                        command.getMethod(),
                        command.getRequestKey());
            // membership yeni bir komut ekledi: bu sürüm onu tanımıyor, şema evriminin beklenen hali.
            case UNKNOWN ->
                LOG.atWarn()
                        .addKeyValue("event.id", command.getEventId())
                        .addKeyValue("membership.id", command.getMembershipId())
                        .log("Membership payment command not known, skipped");
        }
    }
}
