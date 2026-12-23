package com.reservation.platform.ratelimit;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.time.Duration;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Bir istek sınırının ayarı (ADR-0077): çağıran başına bir pencerede en çok {@code limit} istek. Pencereler saate
 * hizalıdır (dakikalık pencere her dakikanın başında açılır); sınırı aşan istek pencerenin bitişine kadar reddedilir.
 *
 * @param limit penceredeki en çok istek; en az 1
 * @param window pencerenin süresi; en az 1 saniye
 */
public record RateLimitPolicy(
        @DefaultValue("600") long limit, @DefaultValue("1m") Duration window) {

    public RateLimitPolicy {
        // Uygulama açılmaz; log satırı: "PLT-SYS-0003 [reservation.rate-limit.policies.*.limit, 0]".
        if (limit < 1) {
            throw new SystemException(
                    PlatformErrorCodes.CONFIGURATION_INVALID, null, "reservation.rate-limit.policies.*.limit", limit);
        }
        if (window.compareTo(Duration.ofSeconds(1)) < 0) {
            throw new SystemException(
                    PlatformErrorCodes.CONFIGURATION_INVALID, null, "reservation.rate-limit.policies.*.window", window);
        }
    }
}
