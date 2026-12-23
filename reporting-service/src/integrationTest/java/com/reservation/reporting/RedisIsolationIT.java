package com.reservation.reporting;

import com.reservation.platform.test.AbstractRedisIsolationIT;

/** Redis sınırı (ADR-0029, ADR-0085): kendi kullanıcısı, kendi öneki; başka servisin anahtarına erişim yok. */
class RedisIsolationIT extends AbstractRedisIsolationIT {}
