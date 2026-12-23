package com.reservation.platform.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** İstek sınırının ayarı açılışta denetlenir (ADR-0077): sıfır sınır ya da saniyeden kısa pencere yapılandırma hatası. */
class RateLimitPolicyTest {

    @Test
    void theLimitIsAtLeastOne() {
        assertThatThrownBy(() -> new RateLimitPolicy(0, Duration.ofMinutes(1)))
                .isInstanceOfSatisfying(SystemException.class, exception -> {
                    assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID);
                    assertThat(exception.args()).containsExactly("reservation.rate-limit.policies.*.limit", 0L);
                });
    }

    @Test
    void theWindowIsAtLeastOneSecond() {
        assertThatThrownBy(() -> new RateLimitPolicy(10, Duration.ofMillis(999)))
                .isInstanceOfSatisfying(SystemException.class, exception -> {
                    assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID);
                    assertThat(exception.args())
                            .containsExactly("reservation.rate-limit.policies.*.window", Duration.ofMillis(999));
                });
    }
}
