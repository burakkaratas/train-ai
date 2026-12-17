package com.reservation.platform.error.admin;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Hata kataloğu önbelleğinin ayarı ({@code reservation.errors.cache.*}, ADR-0027, ADR-0030).
 *
 * @param refresh servis belleğindeki kopya (L1) bu süreden eskiyse okunduğunda arka planda yenilenir. Değişiklik
 *     duyurusu (Redis pub/sub) kaçarsa ya da Redis yoksa, başka bir servis kopyasındaki değişiklik en geç bu kadar
 *     sonra görünür.
 * @param sharedTtl Redis'teki paylaşılan kopyanın (L2) süresi. Elle SQL ile yapılan, duyurulmamış değişiklik en geç
 *     {@code sharedTtl + refresh} sonra görünür.
 */
@ConfigurationProperties("reservation.errors.cache")
public record ErrorMessageCacheProperties(
        @DefaultValue("5m") Duration refresh,
        @DefaultValue("5m") Duration sharedTtl) {}
