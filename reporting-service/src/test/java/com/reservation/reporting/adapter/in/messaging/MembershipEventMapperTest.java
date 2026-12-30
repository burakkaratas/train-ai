package com.reservation.reporting.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.events.membership.MembershipStatus;
import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.events.payment.MembershipPaymentEventType;
import com.reservation.platform.error.SystemException;
import com.reservation.reporting.domain.MembershipChange;
import com.reservation.reporting.domain.MembershipFee;
import com.reservation.reporting.domain.MembershipState;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.EnumSource.Mode;

/** Üyelik ve üyelik ücreti olaylarından okuma modeline (ADR-0107); alanların tamamı sözleşme testinde. */
class MembershipEventMapperTest {

    static final Instant START = Instant.parse("2026-12-01T10:00:00Z");
    static final Instant CHANGED = Instant.parse("2027-01-01T10:00:00Z");
    static final UUID MEMBERSHIP = UUID.fromString("0193f0a0-0000-7000-8000-000000000071");
    static final UUID PROVIDER = UUID.randomUUID();

    @Test
    void anOpenMembershipHasNotEnded() {
        for (MembershipStatus open : new MembershipStatus[] {MembershipStatus.ACTIVE, MembershipStatus.PAST_DUE}) {
            MembershipChange change =
                    MembershipEventMapper.change(membership(open).build());

            assertThat(change.state().name()).isEqualTo(open.name());
            assertThat(change.startedAt()).isEqualTo(START);
            assertThat(change.endedAt()).isNull();
        }
    }

    /** Kapanmış üyelik bir daha değişmez: ayrıldığı an son olayının anı. */
    @Test
    void aClosedMembershipEndedWhenItLastChanged() {
        assertThat(MembershipEventMapper.change(
                                membership(MembershipStatus.CANCELED).build())
                        .endedAt())
                .isEqualTo(CHANGED);
        MembershipChange expired = MembershipEventMapper.change(
                membership(MembershipStatus.EXPIRED).build());
        assertThat(expired.state()).isEqualTo(MembershipState.EXPIRED);
        assertThat(expired.endedAt()).isEqualTo(CHANGED);
    }

    /** step-15.7'den önceki olay: başlangıç kimlikten; v7 olmayan kimlikten okunamaz. */
    @Test
    void anOlderEventStartsWhenItsIdWasMade() {
        MembershipChange change = MembershipEventMapper.change(
                membership(MembershipStatus.ACTIVE).setStartedAt(null).build());

        assertThat(change.startedAt()).isEqualTo(Instant.ofEpochMilli(0x0193f0a00000L));
        MembershipEvent unreadable = membership(MembershipStatus.ACTIVE)
                .setStartedAt(null)
                .setMembershipId(UUID.randomUUID().toString())
                .build();
        assertThatThrownBy(() -> MembershipEventMapper.change(unreadable)).isInstanceOf(SystemException.class);
    }

    @Test
    void anUnknownStatusIsNotSkipped() {
        MembershipEvent event = membership(MembershipStatus.UNKNOWN).build();

        assertThatThrownBy(() -> MembershipEventMapper.change(event)).isInstanceOf(SystemException.class);
    }

    @Test
    void aCapturedFeeIsRevenue() {
        MembershipFee fee = MembershipPaymentEventMapper.fee(
                payment(MembershipPaymentEventType.CAPTURED).build());

        assertThat(fee).isNotNull();
        assertThat(fee.providerId()).isEqualTo(PROVIDER);
        assertThat(fee.membershipId()).isEqualTo(MEMBERSHIP);
        assertThat(fee.period()).isEqualTo(2);
        assertThat(fee.amount()).isEqualByComparingTo("149.90");
        assertThat(fee.currency()).isEqualTo("TRY");
        assertThat(fee.occurredAt()).isEqualTo(CHANGED);
    }

    @ParameterizedTest
    @EnumSource(value = MembershipPaymentEventType.class, mode = Mode.EXCLUDE, names = "CAPTURED")
    void anythingElseIsNot(MembershipPaymentEventType type) {
        assertThat(MembershipPaymentEventMapper.fee(payment(type).build())).isNull();
    }

    /** step-15.7'den önceki olay: sağlayıcısız ve tutarsız ücret toplanamaz. */
    @Test
    void aFeeWithoutAProviderOrAnAmountIsUnreadable() {
        MembershipPaymentEvent noProvider =
                payment(MembershipPaymentEventType.CAPTURED).setProviderId(null).build();
        MembershipPaymentEvent noAmount =
                payment(MembershipPaymentEventType.CAPTURED).setAmount(null).build();
        MembershipPaymentEvent noCurrency =
                payment(MembershipPaymentEventType.CAPTURED).setCurrency(null).build();

        for (MembershipPaymentEvent event : new MembershipPaymentEvent[] {noProvider, noAmount, noCurrency}) {
            assertThatThrownBy(() -> MembershipPaymentEventMapper.fee(event)).isInstanceOf(SystemException.class);
        }
    }

    private static MembershipEvent.Builder membership(MembershipStatus status) {
        return MembershipEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setOccurredAt(CHANGED)
                .setMembershipId(MEMBERSHIP.toString())
                .setVersion(4)
                .setStatus(status)
                .setCustomerId(UUID.randomUUID().toString())
                .setProviderId(PROVIDER.toString())
                .setPlanId(UUID.randomUUID().toString())
                .setPlanVersion(1)
                .setDiscountPercent(10)
                .setEarlyAccessHours(0)
                .setValidUntil(CHANGED)
                .setCancelRequested(false)
                .setStartedAt(START);
    }

    private static MembershipPaymentEvent.Builder payment(MembershipPaymentEventType type) {
        return MembershipPaymentEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(CHANGED)
                .setMembershipId(MEMBERSHIP.toString())
                .setPeriod(2)
                .setRequestKey("key")
                .setPaymentId(UUID.randomUUID().toString())
                .setProviderId(PROVIDER.toString())
                .setAmount(new BigDecimal("149.90"))
                .setCurrency("TRY");
    }
}
