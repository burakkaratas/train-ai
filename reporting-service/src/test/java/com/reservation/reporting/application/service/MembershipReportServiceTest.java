package com.reservation.reporting.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.reporting.application.port.out.MembershipReadModel;
import com.reservation.reporting.domain.DayRange;
import com.reservation.reporting.domain.MembershipReport;
import com.reservation.reporting.domain.MembershipRevenue;
import com.reservation.reporting.domain.ReportScope;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Üyelik raporları (ADR-0107): kapsam ve aralık okuma modeline olduğu gibi; ikisi ayrı anahtarla önbellekte. */
class MembershipReportServiceTest {

    static final ReportScope SCOPE = new ReportScope.Provider(UUID.randomUUID());
    static final DayRange DAYS = new DayRange(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-08"));

    final List<String> calls = new ArrayList<>();
    final MembershipReport members = new MembershipReport(List.of(), null);
    final MembershipRevenue revenue = new MembershipRevenue(List.of(), null);
    final RecordingReportCache cache = new RecordingReportCache();
    final MembershipReportService service = new MembershipReportService(
            new MembershipReadModel() {
                @Override
                public MembershipReport members(ReportScope scope, DayRange days) {
                    calls.add("members " + scope + " " + days);
                    return members;
                }

                @Override
                public MembershipRevenue revenue(ReportScope scope, DayRange days) {
                    calls.add("revenue " + scope + " " + days);
                    return revenue;
                }
            },
            cache);

    @Test
    void bothReportsAreReadWithTheScopeAndCachedApart() {
        assertThat(service.members(SCOPE, DAYS)).isSameAs(members);
        assertThat(service.revenue(SCOPE, DAYS)).isSameAs(revenue);

        assertThat(calls).containsExactly("members " + SCOPE + " " + DAYS, "revenue " + SCOPE + " " + DAYS);
        Map<String, @Nullable Object> days = Map.of("from", DAYS.from(), "to", DAYS.to());
        assertThat(cache.requests)
                .containsExactly(
                        new RecordingReportCache.Request(SCOPE, "memberships", days),
                        new RecordingReportCache.Request(SCOPE, "membership-revenue", days));
    }
}
