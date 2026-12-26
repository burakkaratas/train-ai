package com.reservation.saga.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.saga.domain.Command.CancelBooking;
import com.reservation.saga.domain.Command.Charge;
import com.reservation.saga.domain.Command.ConfirmBooking;
import com.reservation.saga.domain.Command.ConfirmSale;
import com.reservation.saga.domain.Command.FailBooking;
import com.reservation.saga.domain.Command.KeepBooking;
import com.reservation.saga.domain.Command.Refund;
import com.reservation.saga.domain.Command.ReleaseSale;
import com.reservation.saga.domain.Command.ReopenBooking;
import com.reservation.saga.domain.Reply.Captured;
import com.reservation.saga.domain.Reply.Declined;
import com.reservation.saga.domain.Reply.PaymentFailed;
import com.reservation.saga.domain.Reply.Refunded;
import com.reservation.saga.domain.Reply.Rejected;
import com.reservation.saga.domain.Reply.ReleaseRejected;
import com.reservation.saga.domain.Reply.Released;
import com.reservation.saga.domain.Reply.Sold;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Ödeme ve iptal saga'larının durum makinesi (ADR-0076, ADR-0094): saf geçişler, yanıtın eşleşmesi, yeniden gönderimin beklemesi. */
class SagaTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final Duration TIMEOUT = Duration.ofSeconds(30);
    static final UUID PAYMENT = UUID.randomUUID();
    static final BookingSnapshot BOOKING = new BookingSnapshot(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            new BigDecimal("480.00"),
            "TRY",
            "card",
            "key",
            new Allocation.Slot(UUID.randomUUID(), UUID.randomUUID()));

    /** İptal isteğinin görüntüsü: yöntem yok, anahtar rezervasyondan ve sürümünden (ADR-0094). */
    static final BookingSnapshot CANCELLATION = new BookingSnapshot(
            BOOKING.bookingId(),
            BOOKING.customerId(),
            BOOKING.providerId(),
            BOOKING.amount(),
            BOOKING.currency(),
            null,
            "cancel:" + BOOKING.bookingId() + ":3",
            BOOKING.allocation());

    final Transition started = Saga.start(UUID.randomUUID(), BOOKING, NOW, TIMEOUT);

    Transition on(Saga saga, Reply reply, Duration after) {
        return saga.on(reply, NOW.plus(after), TIMEOUT).orElseThrow();
    }

    @Test
    void aSagaStartsByCharging() {
        Saga saga = started.saga();

        assertThat(saga.status()).isEqualTo(SagaStatus.CHARGING);
        assertThat(saga.deadline()).isEqualTo(NOW.plus(TIMEOUT));
        assertThat(saga.attempts()).isZero();
        assertThat(saga.version()).isZero();
        assertThat(saga.paymentId()).isNull();
        assertThat(started.command()).isEqualTo(new Charge(BOOKING));
    }

    /** Para alındı, satıldı: CONFIRMED; her adım yeni son tarih ve sürüm, biten saga'nın son tarihi yok. */
    @Test
    void aCapturedAndSoldPaymentConfirmsTheBooking() {
        Transition captured = on(started.saga(), new Captured(PAYMENT), Duration.ofSeconds(1));
        Transition sold = on(captured.saga(), new Sold(PAYMENT), Duration.ofSeconds(2));

        assertThat(captured.saga().status()).isEqualTo(SagaStatus.CONFIRMING_SALE);
        assertThat(captured.saga().paymentId()).isEqualTo(PAYMENT);
        assertThat(captured.saga().deadline()).isEqualTo(NOW.plusSeconds(1).plus(TIMEOUT));
        assertThat(captured.saga().version()).isEqualTo(1);
        assertThat(captured.command()).isEqualTo(new ConfirmSale(BOOKING, PAYMENT));
        assertThat(sold.saga().status()).isEqualTo(SagaStatus.CONFIRMED);
        assertThat(sold.saga().deadline()).isNull();
        assertThat(sold.saga().version()).isEqualTo(2);
        assertThat(sold.saga().updatedAt()).isEqualTo(NOW.plusSeconds(2));
        assertThat(sold.saga().createdAt()).isEqualTo(NOW);
        assertThat(sold.command()).isEqualTo(new ConfirmBooking(PAYMENT));
    }

    /** Satılamadı: telafi, para iade edilir, sonra FAILED. */
    @Test
    void aRejectedSaleIsCompensated() {
        Transition captured = on(started.saga(), new Captured(PAYMENT), Duration.ZERO);
        Transition rejected = on(captured.saga(), new Rejected(PAYMENT), Duration.ZERO);
        Transition refunded = on(rejected.saga(), new Refunded(PAYMENT), Duration.ZERO);

        assertThat(rejected.saga().status()).isEqualTo(SagaStatus.REFUNDING);
        assertThat(rejected.command()).isEqualTo(new Refund(PAYMENT));
        assertThat(refunded.saga().status()).isEqualTo(SagaStatus.FAILED);
        assertThat(refunded.command()).isEqualTo(new FailBooking(PAYMENT));
    }

    /** Para alınamadı: booking yeniden açılır, nedeniyle; sağlayıcıya ulaşılamadıysa sabit neden. */
    @Test
    void anUncapturedPaymentReopensTheBooking() {
        Transition declined = on(started.saga(), new Declined("INSUFFICIENT_FUNDS"), Duration.ZERO);
        Transition failed = on(started.saga(), new PaymentFailed(), Duration.ZERO);

        assertThat(declined.saga().status()).isEqualTo(SagaStatus.PAYMENT_FAILED);
        assertThat(declined.saga().failure()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(declined.saga().deadline()).isNull();
        assertThat(declined.command()).isEqualTo(new ReopenBooking("INSUFFICIENT_FUNDS"));
        assertThat(failed.command()).isEqualTo(new ReopenBooking(Saga.PROVIDER_UNREACHABLE));
    }

    /**
     * Beklenmeyen yanıt saga'yı değiştirmez: şimdiki adımın değil (tekrar gelen, geç gelen) ya da başka bir ödemenin.
     * En az bir kez teslim bu yüzden zararsız.
     */
    @Test
    void anUnexpectedReplyIsIgnored() {
        Saga charging = started.saga();
        Saga confirming = on(charging, new Captured(PAYMENT), Duration.ZERO).saga();
        Saga refunding = on(confirming, new Rejected(PAYMENT), Duration.ZERO).saga();
        Saga confirmed = on(confirming, new Sold(PAYMENT), Duration.ZERO).saga();
        UUID other = UUID.randomUUID();

        for (Reply reply : List.of(new Refunded(PAYMENT), new Sold(PAYMENT), new Rejected(PAYMENT))) {
            assertThat(charging.on(reply, NOW, TIMEOUT)).as("%s", reply).isEmpty();
        }
        for (Reply reply : List.of(
                new Captured(PAYMENT), new Declined("x"), new PaymentFailed(), new Sold(other), new Rejected(other))) {
            assertThat(confirming.on(reply, NOW, TIMEOUT)).as("%s", reply).isEmpty();
        }
        for (Reply reply : List.of(new Captured(PAYMENT), new Sold(PAYMENT), new Refunded(other))) {
            assertThat(refunding.on(reply, NOW, TIMEOUT)).as("%s", reply).isEmpty();
        }
        assertThat(confirmed.on(new Sold(PAYMENT), NOW, TIMEOUT)).isEmpty();
    }

    /** Son tarih geçti: aynı komut, bekleme her denemede iki katı, en çok beş dakika; adım ilerleyince sıfırlanır. */
    @Test
    void anOverdueStepIsResentWithABackoff() {
        Saga saga = started.saga();
        List<Duration> waits = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            Transition retry = saga.retried(NOW, TIMEOUT).orElseThrow();
            assertThat(retry.command()).isEqualTo(new Charge(BOOKING));
            saga = retry.saga();
            waits.add(Duration.between(NOW, saga.deadline()));
        }

        assertThat(waits)
                .containsExactly(
                        Duration.ofMinutes(1),
                        Duration.ofMinutes(2),
                        Duration.ofMinutes(4),
                        Saga.MAX_BACKOFF,
                        Saga.MAX_BACKOFF);
        assertThat(saga.attempts()).isEqualTo(5);
        assertThat(saga.version()).isEqualTo(5);
        Saga next = on(saga, new Captured(PAYMENT), Duration.ZERO).saga();
        assertThat(next.attempts()).isZero();
        assertThat(next.retried(NOW, TIMEOUT).orElseThrow().command()).isEqualTo(new ConfirmSale(BOOKING, PAYMENT));
    }

    @Test
    void theRefundIsResentToo() {
        Saga confirming =
                on(started.saga(), new Captured(PAYMENT), Duration.ZERO).saga();
        Saga refunding = on(confirming, new Rejected(PAYMENT), Duration.ZERO).saga();

        assertThat(refunding.retried(NOW, TIMEOUT).orElseThrow().command()).isEqualTo(new Refund(PAYMENT));
    }

    /** Bitmiş saga yeniden göndermez; çok uzun süren adımda kaydırma taşmaz. */
    @Test
    void anEndedSagaIsNotResent() {
        Saga ended = on(started.saga(), new Declined("x"), Duration.ZERO).saga();
        Saga longRunning =
                new Saga(UUID.randomUUID(), BOOKING, SagaStatus.CHARGING, null, null, null, 100, NOW, 0, NOW, NOW);

        assertThat(ended.retried(NOW, TIMEOUT)).isEmpty();
        assertThat(longRunning.retried(NOW, TIMEOUT).orElseThrow().saga().deadline())
                .isEqualTo(NOW.plus(Saga.MAX_BACKOFF));
    }

    @Test
    void onlyTheWaitingStepsAreActive() {
        assertThat(List.of(SagaStatus.values()).stream().filter(SagaStatus::isActive))
                .containsExactly(
                        SagaStatus.CHARGING,
                        SagaStatus.CONFIRMING_SALE,
                        SagaStatus.REFUNDING,
                        SagaStatus.RELEASING_SALE,
                        SagaStatus.REFUNDING_CANCELLATION);
    }

    /** İptal saga'sı (ADR-0094): satış geri alınır, para iade edilir, booking'e CANCEL; ödeme ve neden baştan. */
    @Test
    void aCancellationReleasesTheSaleThenRefunds() {
        Transition start = Saga.startCancellation(UUID.randomUUID(), CANCELLATION, PAYMENT, "CUSTOMER", NOW, TIMEOUT);
        Saga releasing = start.saga();

        Transition refunding = on(releasing, new Released(PAYMENT), Duration.ofSeconds(2));
        Transition cancelled = on(refunding.saga(), new Refunded(PAYMENT), Duration.ofSeconds(5));

        assertThat(releasing.status()).isEqualTo(SagaStatus.RELEASING_SALE);
        assertThat(releasing.paymentId()).isEqualTo(PAYMENT);
        assertThat(releasing.cancellation()).isEqualTo("CUSTOMER");
        assertThat(releasing.booking().method()).isNull();
        assertThat(releasing.deadline()).isEqualTo(NOW.plus(TIMEOUT));
        assertThat(start.command()).isEqualTo(new ReleaseSale(CANCELLATION, PAYMENT, "CUSTOMER"));
        assertThat(refunding.saga().status()).isEqualTo(SagaStatus.REFUNDING_CANCELLATION);
        assertThat(refunding.saga().deadline()).isEqualTo(NOW.plus(TIMEOUT).plusSeconds(2));
        assertThat(refunding.command()).isEqualTo(new Refund(PAYMENT));
        assertThat(cancelled.saga().status()).isEqualTo(SagaStatus.CANCELLED);
        assertThat(cancelled.saga().deadline()).isNull();
        assertThat(cancelled.saga().cancellation()).isEqualTo("CUSTOMER");
        assertThat(cancelled.saga().version()).isEqualTo(2);
        assertThat(cancelled.command()).isEqualTo(new CancelBooking(PAYMENT));
    }

    /** inventory geri almayı reddetti (etkinlik başlamış): CANCEL_REJECTED, booking'e KEEP nedeniyle; iade yok. */
    @Test
    void aRejectedReleaseKeepsTheBooking() {
        Saga releasing = Saga.startCancellation(UUID.randomUUID(), CANCELLATION, PAYMENT, "CUSTOMER", NOW, TIMEOUT)
                .saga();

        Transition rejected = on(releasing, new ReleaseRejected(PAYMENT, "INV-BUS-0021"), Duration.ZERO);

        assertThat(rejected.saga().status()).isEqualTo(SagaStatus.CANCEL_REJECTED);
        assertThat(rejected.saga().failure()).isEqualTo("INV-BUS-0021");
        assertThat(rejected.saga().deadline()).isNull();
        assertThat(rejected.command()).isEqualTo(new KeepBooking("INV-BUS-0021"));
        assertThat(rejected.saga().retried(NOW, TIMEOUT)).isEmpty();
    }

    /** İptal adımları da beklenmeyen yanıtı yok sayar ve süresi geçince komutunu yeniden gönderir. */
    @Test
    void theCancellationStepsIgnoreUnexpectedRepliesAndResend() {
        Saga releasing = Saga.startCancellation(
                        UUID.randomUUID(), CANCELLATION, PAYMENT, "EVENT_CANCELLED", NOW, TIMEOUT)
                .saga();
        Saga refunding = on(releasing, new Released(PAYMENT), Duration.ZERO).saga();
        UUID other = UUID.randomUUID();

        for (Reply reply : List.of(
                new Captured(PAYMENT),
                new Sold(PAYMENT),
                new Rejected(PAYMENT),
                new Refunded(PAYMENT),
                new Released(other),
                new ReleaseRejected(other, "x"))) {
            assertThat(releasing.on(reply, NOW, TIMEOUT)).as("%s", reply).isEmpty();
        }
        for (Reply reply : List.of(new Released(PAYMENT), new Refunded(other), new Sold(PAYMENT))) {
            assertThat(refunding.on(reply, NOW, TIMEOUT)).as("%s", reply).isEmpty();
        }
        for (Reply reply : List.of(new Released(PAYMENT), new ReleaseRejected(PAYMENT, "x"))) {
            assertThat(started.saga().on(reply, NOW, TIMEOUT)).as("%s", reply).isEmpty();
        }
        assertThat(releasing.retried(NOW.plus(TIMEOUT), TIMEOUT).orElseThrow().command())
                .isEqualTo(new ReleaseSale(CANCELLATION, PAYMENT, "EVENT_CANCELLED"));
        assertThat(refunding.retried(NOW.plus(TIMEOUT), TIMEOUT).orElseThrow().command())
                .isEqualTo(new Refund(PAYMENT));
    }
}
