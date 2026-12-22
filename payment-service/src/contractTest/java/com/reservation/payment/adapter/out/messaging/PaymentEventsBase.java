package com.reservation.payment.adapter.out.messaging;

import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.contract.ProducerMessagingContract;
import com.reservation.platform.contract.SentMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * payment'ın olaylarının sözleşmelerinde üretici tarafı (ADR-0048, ADR-0074): booking ve inventory için
 * ({@code contracts/<tüketici>/events}). Tetik yayıncıyı ({@link KafkaPaymentEvents}) gerçek eşlemesiyle çağırır, broker
 * yerine platformun şablonu yakalar. HTTP sözleşmelerinin tabanı ayrı ({@code adapter.in.web.BookingBase}).
 */
@SpringJUnitConfig(ProducerMessagingContract.class)
public abstract class PaymentEventsBase {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");
    static final Instant AT = Instant.parse("2026-12-21T10:01:00Z");

    @Autowired
    SentMessages sent;

    private KafkaPaymentEvents events;

    @BeforeEach
    protected void publisher() {
        AvroEventTrust.install();
        sent.clear();
        events = new KafkaPaymentEvents(
                sent.template(),
                new KafkaPublishCircuit(ReservationCircuitBreakers.noop(), CircuitBreakerSettings.defaults()));
    }

    /** Para alındı: inventory satar. */
    public void paymentCaptured() {
        events.publish(payment("b3", "93", PaymentStatus.CAPTURED, null), AT);
    }

    /** Sağlayıcı reddetti: booking yeniden ödeme açar, nedeni gösterir. */
    public void paymentDeclined() {
        events.publish(payment("b4", "94", PaymentStatus.DECLINED, "INSUFFICIENT_FUNDS"), AT);
    }

    /** Satılamayan rezervasyonun parası iade edildi: booking FAILED yazar. */
    public void paymentRefunded() {
        events.publish(payment("b5", "95", PaymentStatus.REFUNDED, null), AT.plusSeconds(1));
    }

    private static Payment payment(String booking, String id, PaymentStatus status, @Nullable String reason) {
        return new Payment(
                new PaymentId(uuid(id)),
                uuid(booking),
                CUSTOMER,
                PROVIDER,
                Money.of(new BigDecimal("480.00"), "TRY"),
                "card",
                status,
                reason,
                status == PaymentStatus.DECLINED ? null : "sim-" + id,
                AT,
                AT);
    }

    private static UUID uuid(String suffix) {
        return UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + suffix);
    }
}
