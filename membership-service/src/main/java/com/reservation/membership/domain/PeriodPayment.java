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
 * @param retryAt alınamayan yenileme ücretinin kendiliğinden yeniden deneneceği an (ADR-0106); yoksa yalnızca müşteri dener
 */
public record PeriodPayment(
        int attempt,
        String method,
        @Nullable Instant resendAt,
        @Nullable String failure,
        @Nullable Instant retryAt) {

    static final int FIRST = 1;

    public PeriodPayment {
        Objects.requireNonNull(method, "method");
    }

    /** Dönemin ilk denemesi. */
    static PeriodPayment firstAttempt(String method, Instant resendAt) {
        return new PeriodPayment(FIRST, method, resendAt, null, null);
    }

    /** Sonuç bekleniyor: para alınmış olabilir. Bu sırada yeni deneme, vazgeçme ve süre aşımı yok. */
    public boolean inProgress() {
        return resendAt != null;
    }

    PeriodPayment resendAt(Instant next) {
        return new PeriodPayment(attempt, method, next, null, null);
    }

    PeriodPayment retried(String nextMethod, Instant resendAt) {
        return new PeriodPayment(attempt + 1, nextMethod, resendAt, null, null);
    }

    PeriodPayment captured() {
        return new PeriodPayment(attempt, method, null, null, null);
    }

    PeriodPayment failed(String reason, @Nullable Instant nextTry) {
        return new PeriodPayment(attempt, method, null, reason, nextTry);
    }
}
