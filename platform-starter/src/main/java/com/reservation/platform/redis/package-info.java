/**
 * Redis bağlantısı (ADR-0029): tek Redis, servis başına ACL kullanıcısı ve anahtar öneki. Servis önekini verir
 * ({@code reservation.redis.namespace}), bağlantı ayarları ve anahtar adları ({@link RedisNamespace}) buradan gelir.
 * Redis kullanmayan proje bu ayarı vermez; ona hiçbir şey eklenmez. Gateway step-12'den beri hız sınırı sayaçları için
 * Redis kullanır (ADR-0077).
 */
@NullMarked
package com.reservation.platform.redis;

import org.jspecify.annotations.NullMarked;
