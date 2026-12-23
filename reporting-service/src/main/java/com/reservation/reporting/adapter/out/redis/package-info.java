/**
 * Raporların önbelleği (ADR-0085): Redis, servisin kullanıcısı ve öneki ({@code reporting:}, ADR-0029). Redis'e
 * bağımlılık yalnızca bu pakette (ArchUnit {@code REDIS_STAYS_IN_ITS_ADAPTER}).
 */
@NullMarked
package com.reservation.reporting.adapter.out.redis;

import org.jspecify.annotations.NullMarked;
