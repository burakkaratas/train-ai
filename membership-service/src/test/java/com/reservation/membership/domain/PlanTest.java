package com.reservation.membership.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

class PlanTest {

    static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    static final Instant LATER = NOW.plusSeconds(60);
    static final Requester ORHAN = Requester.user(UUID.randomUUID());
    static final Requester ZEYNEP = Requester.user(UUID.randomUUID());
    static final Requester ADA = Requester.administrator(UUID.randomUUID());
    static final PlanTerms TERMS = terms("149.90");
    static final PlanTerms DEARER = terms("199.90");

    final Plan plan = Plan.open(PlanId.newId(NOW.toEpochMilli()), ORHAN, "  Altın ", TERMS, NOW);

    @Test
    void aNewPlanIsOpenWithItsFirstVersion() {
        assertThat(plan.name()).isEqualTo("Altın");
        assertThat(plan.providerId()).isEqualTo(ORHAN.asProvider());
        assertThat(plan.current()).isEqualTo(new PlanVersion(1, TERMS, NOW));
        assertThat(plan.createdAt()).isEqualTo(NOW);
        assertThat(plan.isClosed()).isFalse();
        assertThat(plan.revision()).isZero();
    }

    @Test
    void newTermsAreANewVersion() {
        Plan published = plan.publish(DEARER, ORHAN, LATER);

        assertThat(published.current()).isEqualTo(new PlanVersion(2, DEARER, LATER));
        assertThat(published.revision()).isEqualTo(1);
        assertThat(published.createdAt()).isEqualTo(NOW);
        // Eski nesne ve sürümü olduğu gibi.
        assertThat(plan.current().terms()).isEqualTo(TERMS);
    }

    @Test
    void theSameTermsAreNotANewVersion() {
        rejected(() -> plan.publish(terms("149.9"), ORHAN, LATER), Reason.CONFLICT, "MBR-BUS-0003");
    }

    @Test
    void aClosedPlanDoesNotChangeAgain() {
        Plan closed = plan.close(ORHAN, LATER);

        assertThat(closed.closedAt()).isEqualTo(LATER);
        assertThat(closed.current()).isEqualTo(plan.current());
        assertThat(closed.revision()).isEqualTo(1);
        rejected(() -> closed.publish(DEARER, ORHAN, LATER), Reason.CONFLICT, "MBR-BUS-0002");
        rejected(() -> closed.close(ORHAN, LATER), Reason.CONFLICT, "MBR-BUS-0002");
    }

    /** Başkasının planı "yok"; yönetici muaf (ADR-0014). */
    @Test
    void onlyTheOwnerAndTheAdminManageThePlan() {
        rejected(() -> plan.publish(DEARER, ZEYNEP, LATER), Reason.NOT_FOUND, "MBR-BUS-0001");
        rejected(() -> plan.close(ZEYNEP, LATER), Reason.NOT_FOUND, "MBR-BUS-0001");

        assertThat(plan.publish(DEARER, ADA, LATER).providerId()).isEqualTo(ORHAN.asProvider());
        assertThat(plan.close(ADA, LATER).isClosed()).isTrue();
    }

    /** Kimlik adreste düz UUID olarak yazılır ({@code Location}). */
    @Test
    void theIdentityIsWrittenAsItsValue() {
        assertThat(plan.id()).hasToString(plan.id().value().toString());
    }

    private static PlanTerms terms(String amount) {
        return new PlanTerms(Money.of(new BigDecimal(amount), "TRY"), 1, 10, 24, 5);
    }

    private static void rejected(ThrowingCallable command, Reason reason, String code) {
        assertThatThrownBy(command).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.reason()).isEqualTo(reason);
            assertThat(e.code()).isEqualTo(code);
        });
    }
}
