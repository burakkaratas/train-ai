package com.reservation.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Membership;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.platform.error.BusinessException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Üyeliğin tutmaya etkisinin ortak parçası (ADR-0105): kopyanın sürümü ve süresi, kotanın ayrılması ve geri verilmesi. */
class MemberHoldsTest {

    static final Instant NOW = EventServiceTest.NOW;
    static final UUID CUSTOMER = UUID.randomUUID();
    static final ProviderId PROVIDER = new ProviderId(UUID.randomUUID());
    static final MemberBenefits GOLD = new MemberBenefits(10, Duration.ofDays(2), 3);

    final SlotHoldServiceTest.MovableClock clock = new SlotHoldServiceTest.MovableClock(NOW);
    final InMemoryMembershipRepository memberships = new InMemoryMembershipRepository();
    final InMemoryHoldQuota quota = new InMemoryHoldQuota(clock);
    final MembershipCopyService copies = new MembershipCopyService(memberships);
    final MemberHolds members =
            new MemberHolds(memberships, quota, new HoldProperties(Duration.ofMinutes(10), Duration.ofMinutes(5), 2));

    @Test
    void anExpiredMembershipGivesNothingEvenWithoutAnEndEvent() {
        copies.apply(membership(1, GOLD, NOW.plusSeconds(1)));

        assertThat(members.benefits(CUSTOMER, PROVIDER, NOW)).isEqualTo(GOLD);
        assertThat(members.benefits(CUSTOMER, PROVIDER, NOW.plusSeconds(1))).isEqualTo(MemberBenefits.NONE);
        assertThat(members.benefits(CUSTOMER, new ProviderId(UUID.randomUUID()), NOW))
                .isEqualTo(MemberBenefits.NONE);
    }

    @Test
    void aLateOlderVersionDoesNotReplaceTheCopy() {
        copies.apply(membership(2, GOLD, NOW.plusSeconds(60)));
        copies.apply(membership(1, MemberBenefits.NONE, NOW.plusSeconds(60)));

        assertThat(members.benefits(CUSTOMER, PROVIDER, NOW)).isEqualTo(GOLD);
    }

    @Test
    void theQuotaStopsTheNextHoldAndThePlanRaisesIt() {
        hold(MemberBenefits.NONE);
        hold(MemberBenefits.NONE);
        assertThatThrownBy(() -> hold(MemberBenefits.NONE))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("INV-BUS-0026"));

        hold(GOLD);
        assertThat(quota.openHolds(CUSTOMER, PROVIDER)).isEqualTo(3);
    }

    @Test
    void aFailedHoldGivesItsPlaceBack() {
        HoldId id = HoldId.newId(NOW.toEpochMilli());

        assertThatThrownBy(() ->
                        members.counted(CUSTOMER, PROVIDER, id, MemberBenefits.NONE, NOW.plusSeconds(60), () -> {
                            throw new BusinessException(BusinessException.Reason.CONFLICT, "INV-BUS-0011", "x");
                        }))
                .isInstanceOf(BusinessException.class);

        assertThat(quota.openHolds(CUSTOMER, PROVIDER)).isZero();
    }

    @Test
    void anUnreachableCounterDoesNotStopTheHold() {
        quota.down();

        assertThat(hold(MemberBenefits.NONE)).isEqualTo("held");
    }

    private String hold(MemberBenefits benefits) {
        HoldId id = HoldId.newId(clock.millis());
        return members.counted(CUSTOMER, PROVIDER, id, benefits, NOW.plusSeconds(60), () -> "held");
    }

    static final UUID ID = UUID.randomUUID();

    static Membership membership(long version, MemberBenefits benefits, Instant validUntil) {
        return new Membership(ID, CUSTOMER, PROVIDER, version, benefits, validUntil);
    }
}
