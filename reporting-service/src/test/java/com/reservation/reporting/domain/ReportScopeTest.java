package com.reservation.reporting.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReportScopeTest {

    private static final UUID REQUESTER = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @Test
    void aProviderSeesItself() {
        assertThat(ReportScope.of(REQUESTER, false, null)).isEqualTo(new ReportScope.Provider(REQUESTER));
    }

    @Test
    void aProviderMayNameItself() {
        assertThat(ReportScope.of(REQUESTER, false, REQUESTER)).isEqualTo(new ReportScope.Provider(REQUESTER));
    }

    @Test
    void aProviderCannotNameAnotherProvider() {
        assertThatThrownBy(() -> ReportScope.of(REQUESTER, false, OTHER))
                .isInstanceOfSatisfying(BusinessException.class, rejected -> {
                    assertThat(rejected.reason()).isEqualTo(Reason.ACCESS_DENIED);
                    assertThat(rejected.code()).isEqualTo("RPT-BUS-0001");
                    assertThat(rejected.args()).containsExactly(OTHER);
                });
    }

    @Test
    void anAdminSeesEveryoneUnlessAProviderIsNamed() {
        assertThat(ReportScope.of(REQUESTER, true, null)).isEqualTo(new ReportScope.Everyone());
        assertThat(ReportScope.of(REQUESTER, true, OTHER)).isEqualTo(new ReportScope.Provider(OTHER));
    }

    @Test
    @SuppressWarnings("NullAway")
    void aProviderScopeNeedsAnId() {
        assertThatThrownBy(() -> new ReportScope.Provider(null)).isInstanceOf(NullPointerException.class);
    }
}
