package com.reservation.membership.domain;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Dönemin son ödeme denemesi (ADR-0104).
 *
 * @param attempt denemenin sırası, 1'den; reddedilen ödemeden sonra müşteri yeniden denerse artar
 * @param method ödeme yöntemi; payment'a olduğu gibi gider
 * @param resendAt sonuç bekleniyorsa komutun yeniden gönderileceği an; sonuçlandıysa yok
 * @param failure para alınamadıysa nedeni
 */
public record PeriodPayment(
        int attempt,
        String method,
        @Nullable Instant resendAt,
        @Nullable String failure) {

    static final int FIRST = 1;

    public PeriodPayment {
        Objects.requireNonNull(method, "method");
    }

    /** Sonuç bekleniyor: para alınmış olabilir. Bu sırada yeni deneme, vazgeçme ve süre aşımı yok. */
    public boolean inProgress() {
        return resendAt != null;
    }

    PeriodPayment resendAt(Instant next) {
        return new PeriodPayment(attempt, method, next, null);
    }

    PeriodPayment retried(String nextMethod, Instant resendAt) {
        return new PeriodPayment(attempt + 1, nextMethod, resendAt, null);
    }

    PeriodPayment settled(@Nullable String reason) {
        return new PeriodPayment(attempt, method, null, reason);
    }
}
