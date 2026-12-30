package com.reservation.reporting.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.reporting.domain.MembershipReport.Members;
import com.reservation.reporting.domain.MembershipReport.PlanMembers;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MembershipReportTest {

    @Test
    void theTotalAddsEveryPlan() {
        MembershipReport report = new MembershipReport(
                List.of(
                        new PlanMembers(UUID.randomUUID(), new Members(10, 2, 3, 8, 5, 4, 1)),
                        new PlanMembers(UUID.randomUUID(), new Members(1, 1, 0, 2, 0, 1, 1))),
                null);

        assertThat(report.total()).isEqualTo(new Members(11, 3, 3, 10, 5, 5, 2));
        assertThat(report.total().churn()).isEqualTo(0.2);
    }

    /** Dönem içinde katılıp ayrılan oranı büyütmez; başta üye yoksa oran yok, sıfır da değil. */
    @Test
    void theChurnIsOfTheMembersAtTheStart() {
        assertThat(new Members(0, 0, 0, 1, 9, 10, 1).churn()).isEqualTo(1.0);
        assertThat(new Members(4, 0, 0, 4, 1, 1, 0).churn()).isEqualTo(0.0);
        assertThat(new Members(1, 0, 0, 0, 2, 1, 0).churn()).isNull();
        assertThat(new MembershipReport(List.of(), null).total().churn()).isNull();
    }
}
