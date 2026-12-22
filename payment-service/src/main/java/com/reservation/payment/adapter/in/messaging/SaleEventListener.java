package com.reservation.payment.adapter.in.messaging;

import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.domain.PaymentId;
import com.reservation.platform.error.BusinessException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code inventory.events}'in dinleyicisi (ADR-0074): parası alınmış rezervasyon satılamadıysa para iade edilir
 * (telafi). Satış payment'ı ilgilendirmez, atlanır.
 *
 * <p>İade tekrarlanabilir: tekrar gelen olay sonucu yeniden yayınlar. Ödeme yoksa ya da alınmamışsa
 * ({@code PAY-BUS-0002}, {@code PAY-BUS-0003}) yeniden denemek bir şey değiştirmez: uyarı yazılır, olay atlanır.
 * Sağlayıcıya ulaşılamazsa hata fırlar: yeniden deneme, denemeler biterse {@code inventory.events.DLT}; booking'in süre
 * aşımı işi iadeyi HTTP ile yeniden dener.
 */
@Component
class SaleEventListener {

    static final String TOPIC = "inventory.events";

    private static final Logger LOG = LoggerFactory.getLogger(SaleEventListener.class);

    private final PaymentCommands payments;

    SaleEventListener(PaymentCommands payments) {
        this.payments = payments;
    }

    @KafkaListener(topics = TOPIC)
    void on(SaleEvent event) {
        if (event.getType() != SaleEventType.REJECTED) {
            return;
        }
        try {
            payments.refund(new PaymentId(UUID.fromString(event.getPaymentId())));
        } catch (BusinessException notRefundable) {
            LOG.atWarn()
                    .addKeyValue("event.action", "payment.refund")
                    .addKeyValue("booking.id", event.getBookingId())
                    .addKeyValue("payment.id", event.getPaymentId())
                    .addKeyValue("error.code", notRefundable.code())
                    .log("Rejected sale not refunded, the payment is not refundable");
        }
    }
}
