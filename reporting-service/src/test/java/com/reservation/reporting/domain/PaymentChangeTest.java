package com.reservation.reporting.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Ödemenin gelire katkısı (ADR-0082): alınan artı, iade eksi, ret ve ulaşılamadı sıfır; ölçek tutarınki. */
class PaymentChangeTest {

    @Test
    void onlyCapturedAndRefundedMoneyCounts() {
        assertThat(change(PaymentOutcome.CAPTURED).signedAmount()).isEqualTo(new BigDecimal("480.00"));
        assertThat(change(PaymentOutcome.REFUNDED).signedAmount()).isEqualTo(new BigDecimal("-480.00"));
        assertThat(change(PaymentOutcome.DECLINED).signedAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(change(PaymentOutcome.FAILED).signedAmount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(PaymentOutcome.values()).hasSize(4);
    }

    private static PaymentChange change(PaymentOutcome outcome) {
        return new PaymentChange(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                outcome,
                new BigDecimal("480.00"),
                "TRY",
                null,
                Instant.parse("2026-12-23T10:00:00Z"),
                2,
                UUID.randomUUID());
    }
}
