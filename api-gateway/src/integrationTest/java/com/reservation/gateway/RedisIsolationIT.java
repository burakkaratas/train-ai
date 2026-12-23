package com.reservation.gateway;

import com.reservation.platform.test.AbstractRedisIsolationIT;

/** Redis sınırı (ADR-0029, ADR-0077): istek sınırının sayaçları gateway kullanıcısıyla, kendi önekinde. */
class RedisIsolationIT extends AbstractRedisIsolationIT {}
