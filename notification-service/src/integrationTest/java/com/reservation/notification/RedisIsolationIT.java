package com.reservation.notification;

import com.reservation.platform.test.AbstractRedisIsolationIT;

/** Redis sınırı (ADR-0029): kendi kullanıcısı, kendi öneki; başka servisin anahtarına erişim yok. */
class RedisIsolationIT extends AbstractRedisIsolationIT {}
