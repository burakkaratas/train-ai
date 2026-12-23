/**
 * İstek sınırı (ADR-0077): çağıran başına, sabit pencerede sayılan istek sayısı. Sayaç Redis'te, servisin kendi
 * önekiyle ve devre kesicili şablonla ({@code ResilientStringRedisTemplate}, ADR-0070); Redis yoksa istek geçer.
 * Bugün gateway kullanır ({@code RateLimit} filtresi); Redis'i olan her servis aynı sınıfı kullanabilir.
 */
@NullMarked
package com.reservation.platform.ratelimit;

import org.jspecify.annotations.NullMarked;
