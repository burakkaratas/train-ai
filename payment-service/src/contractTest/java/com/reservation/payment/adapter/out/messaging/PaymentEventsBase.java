package com.reservation.payment.adapter.out.messaging;

import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.platform.contract.ProducerMessagingContract;
import com.reservation.platform.contract.SentMessages;
import com.reservation.platform.messaging.AvroEventTrust;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

/**
 * payment'ın olaylarının sözleşmelerinde üretici tarafı (ADR-0048, ADR-0076, ADR-0082): saga ve reporting için
 * ({@code contracts/saga/events}, {@code contracts/reporting/events}); üyelik ücretinde membership için
 * ({@code contracts/membership/events}, ADR-0104).
 * Tetik yayıncıyı ({@link OutboxPaymentEvents}) gerçek eşlemesiyle çağırır, broker yerine platformun outbox'ı yakalar
 * (ADR-0075).
 */
@SpringJUnitConfig(ProducerMessagingContract.class)
public abstract class PaymentEventsBase {

    static final UUID CUSTOMER = UUID.fromString("44444444-4444-4444-8444-444444444444");
    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");
    static final Instant AT = Instant.parse("2026-12-21T10:01:00Z");

    @Autowired
    SentMessages sent;

    private OutboxPaymentEvents events;

    @BeforeEach
    protected void publisher() {
        AvroEventTrust.install();
        sent.clear();
        events = new OutboxPaymentEvents(sent.outbox());
    }

    /** Para alındı: saga satışı komut eder. */
    public void paymentCaptured() {
        events.publish(payment("b3", "93", PaymentStatus.CAPTURED, null), AT);
    }

    /** Sağlayıcı reddetti: saga rezervasyonu nedeniyle yeniden açtırır. */
    public void paymentDeclined() {
        events.publish(payment("b4", "94", PaymentStatus.DECLINED, "INSUFFICIENT_FUNDS"), AT);
    }

    /** Sağlayıcıya ulaşılamadı: saga rezervasyonu yeniden açtırır. */
    public void paymentFailed() {
        events.publish(payment("b6", "96", PaymentStatus.FAILED, null), AT);
    }

    /** Satılamayan rezervasyonun parası iade edildi: saga booking'e FAILED yazdırır. */
    public void paymentRefunded() {
        events.publish(payment("b5", "95", PaymentStatus.REFUNDED, null), AT.plusSeconds(1));
    }

    /** Üyelik döneminin ücreti alındı (ADR-0104): membership üyeliği başlatır. */
    public void membershipPaymentCaptured() {
        events.publish(membershipPayment("71", "81", PaymentStatus.CAPTURED, null), AT);
    }

    /** Sağlayıcı reddetti: membership nedenini yazar, müşteri yeniden dener. */
    public void membershipPaymentDeclined() {
        events.publish(membershipPayment("72", "82", PaymentStatus.DECLINED, "INSUFFICIENT_FUNDS"), AT);
    }

    /** Sağlayıcıya ulaşılamadı. */
    public void membershipPaymentFailed() {
        events.publish(membershipPayment("73", "83", PaymentStatus.FAILED, null), AT);
    }

    private static Payment membershipPayment(
            String membership, String id, PaymentStatus status, @Nullable String reason) {
        return payment(
                new PaymentSubject.MembershipPeriod(uuid(membership), 1),
                "membership:" + uuid(membership) + ":1:1",
                id,
                status,
                reason);
    }

    private static Payment payment(String booking, String id, PaymentStatus status, @Nullable String reason) {
        return payment(new PaymentSubject.Booking(uuid(booking)), null, id, status, reason);
    }

    private static Payment payment(
            PaymentSubject subject,
            @Nullable String requestKey,
            String id,
            PaymentStatus status,
            @Nullable String reason) {
        return new Payment(
                new PaymentId(uuid(id)),
                subject,
                CUSTOMER,
                PROVIDER,
                Money.of(new BigDecimal("480.00"), "TRY"),
                "card",
                requestKey,
                status,
                reason,
                status == PaymentStatus.CAPTURED || status == PaymentStatus.REFUNDED ? "sim-" + id : null,
                AT,
                AT,
                // Sürüm (ADR-0082): açıldı 1, sonuç 2, iade 3.
                status == PaymentStatus.REFUNDED ? 3 : 2);
    }

    private static UUID uuid(String suffix) {
        return UUID.fromString("0193f0a0-0000-7000-8000-0000000000" + suffix);
    }
}
