/**
 * Redis bağlantısı (ADR-0029): tek Redis, servis başına ACL kullanıcısı ve anahtar öneki. Servis önekini verir
 * ({@code reservation.redis.namespace}), bağlantı ayarları ve anahtar adları ({@link RedisNamespace}) buradan gelir.
 * Redis kullanmayan proje (gateway, step-12'ye kadar) bu ayarı vermez; ona hiçbir şey eklenmez.
 */
@NullMarked
package com.reservation.platform.redis;

import org.jspecify.annotations.NullMarked;
