package com.reservation.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.SystemException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PaymentTest {

    static final Instant NOW = Instant.parse("2026-12-18T10:00:00.123456789Z");
    /** Mikrosaniyede: tablo (timestamptz) daha incesini tutmaz, domain de keser. */
    static final Instant LATER = Instant.parse("2026-12-18T10:00:01.123456Z");

    final Payment pending = Payment.pending(
            PaymentId.newId(NOW.toEpochMilli()),
            new PaymentSubject.Booking(UUID.randomUUID()),
            UUID.randomUUID(),
            UUID.randomUUID(),
            Money.of(new BigDecimal("750.00"), "TRY"),
            "card",
            "key-1",
            NOW);

    @Test
    void aPaymentStartsPendingAtMicrosecondPrecision() {
        assertThat(pending.status()).isEqualTo(PaymentStatus.PENDING);
        assertThat(pending.createdAt()).isEqualTo(Instant.parse("2026-12-18T10:00:00.123456Z"));
        assertThat(pending.updatedAt()).isEqualTo(pending.createdAt());
        assertThat(pending.declineReason()).isNull();
        assertThat(pending.providerReference()).isNull();
    }

    @Test
    void aCapturedPaymentKeepsTheProviderReference() {
        Payment captured = pending.captured("sim_1", LATER);

        assertThat(captured.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(captured.providerReference()).isEqualTo("sim_1");
        assertThat(captured.updatedAt()).isEqualTo(LATER);
        assertThat(captured.createdAt()).isEqualTo(pending.createdAt());
        assertThat(captured.id()).isEqualTo(pending.id());
        assertThat(captured.subject()).isEqualTo(pending.subject());
        assertThat(captured.requestKey()).isEqualTo("key-1");
        assertThat(captured.customerId()).isEqualTo(pending.customerId());
        assertThat(captured.amount()).isEqualTo(pending.amount());
        assertThat(captured.method()).isEqualTo("card");
    }

    @Test
    void aDeclinedPaymentKeepsTheReason() {
        Payment declined = pending.declined("INSUFFICIENT_FUNDS", LATER);

        assertThat(declined.status()).isEqualTo(PaymentStatus.DECLINED);
        assertThat(declined.declineReason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(declined.providerReference()).isNull();
    }

    @Test
    void aFailedPaymentHasNeither() {
        Payment failed = pending.failed(LATER);

        assertThat(failed.status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(failed.declineReason()).isNull();
        assertThat(failed.providerReference()).isNull();
    }

    @Test
    void aCapturedPaymentIsRefundedWithItsReference() {
        Payment refunded = pending.captured("sim_1", LATER).refunded(LATER.plusSeconds(1));

        assertThat(refunded.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(refunded.providerReference()).isEqualTo("sim_1");
        assertThat(refunded.updatedAt()).isEqualTo(LATER.plusSeconds(1));
    }

    @Test
    void onlyACapturedPaymentIsRefunded() {
        Payment declined = pending.declined("CARD_DECLINED", LATER);

        assertThatThrownBy(() -> declined.refunded(LATER)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo("PAY-BUS-0003");
            assertThat(e.reason()).isEqualTo(BusinessException.Reason.CONFLICT);
        });
    }

    @Test
    void aFinishedPaymentIsNotChargedAgain() {
        Payment captured = pending.captured("sim_1", LATER);

        assertThatThrownBy(() -> captured.captured("sim_2", LATER)).isInstanceOf(SystemException.class);
        assertThatThrownBy(() -> captured.declined("CARD_DECLINED", LATER)).isInstanceOf(SystemException.class);
        assertThatThrownBy(() -> captured.failed(LATER)).isInstanceOf(SystemException.class);
    }

    @ParameterizedTest
    @EnumSource(names = {"PENDING", "CAPTURED"})
    void pendingAndCapturedAreActive(PaymentStatus status) {
        assertThat(status.isActive()).isTrue();
    }

    @ParameterizedTest
    @EnumSource(names = {"DECLINED", "FAILED", "REFUNDED"})
    void theOthersAreNot(PaymentStatus status) {
        assertThat(status.isActive()).isFalse();
    }

    @Test
    void anIdReadsAsItsUuid() {
        assertThat(pending.id()).hasToString(pending.id().value().toString());
    }

    /** Dönem 1'den başlar: sıfırıncı dönemin ücreti bir programlama hatası. */
    @Test
    void aMembershipPeriodStartsAtOne() {
        UUID membership = UUID.randomUUID();

        assertThat(new PaymentSubject.MembershipPeriod(membership, 1).period()).isEqualTo(1);
        assertThatThrownBy(() -> new PaymentSubject.MembershipPeriod(membership, 0))
                .isInstanceOf(SystemException.class);
    }
}
