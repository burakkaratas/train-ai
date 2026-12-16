package com.ticketing.platform.error.admin;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Hata kataloğu önbelleğinin ayarı ({@code ticketing.errors.cache.*}, ADR-0027).
 *
 * @param refresh kopya bu süreden eskiyse okunduğunda arka planda yenilenir. Başka bir servis kopyasında yapılan
 *     değişiklik en geç bu kadar sonra görünür (step-04'e kadar).
 */
@ConfigurationProperties("ticketing.errors.cache")
public record ErrorMessageCacheProperties(
        @DefaultValue("30s") Duration refresh) {}
