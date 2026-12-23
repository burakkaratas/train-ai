package com.reservation.platform.ratelimit;

import java.time.Duration;

/** Bir isteğin istek sınırındaki sonucu (ADR-0077). */
public sealed interface RateLimitDecision {

    /** Sınırın altında: istek geçer. {@code remaining}: pencerede kalan istek sayısı. */
    record Allowed(long remaining) implements RateLimitDecision {}

    /** Sınır doldu: istek reddedilir, {@code retryAfter} sonra yeni pencere açılır. */
    record Limited(Duration retryAfter) implements RateLimitDecision {}

    /** Sayaç okunamadı (Redis yok ya da devresi açık): istek sayılmadan geçer. */
    record Unavailable() implements RateLimitDecision {}
}
