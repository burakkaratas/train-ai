package com.ticketing.notification;

import com.ticketing.platform.test.AbstractRedisIsolationIT;

/** Redis sınırı (ADR-0029): kendi kullanıcısı, kendi öneki; başka servisin anahtarına erişim yok. */
class RedisIsolationIT extends AbstractRedisIsolationIT {}
