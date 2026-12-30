package com.reservation.membership.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Üyeliğin süreleri (ADR-0104, ADR-0106).
 *
 * @param window ilk ücretin alınması için süre
 * @param resendAfter sonucu gelmeyen ödeme komutunun yeniden gönderilme süresi
 * @param reminder dönem sonundan ne kadar önce yenileme hatırlatılır
 * @param retryAfter alınamayan yenileme ücretinin yeniden deneneceği süre
 * @param grace yenileme ücretinin alınması için süre; dolunca üyelik düşer
 */
public record MembershipTerms(
        Duration window, Duration resendAfter, Duration reminder, Duration retryAfter, Duration grace) {

    public MembershipTerms {
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(resendAfter, "resendAfter");
        Objects.requireNonNull(reminder, "reminder");
        Objects.requireNonNull(retryAfter, "retryAfter");
        Objects.requireNonNull(grace, "grace");
    }
}
