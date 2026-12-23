package com.reservation.reporting.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.redis.RedisNamespace;
import com.reservation.reporting.domain.ReportScope;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Önbelleğin anahtarı (ADR-0085): önekli, kapsamlı, parametreler sıralı ve ISO; boş parametre yok. */
class RedisReportCacheKeyTest {

    static final RedisNamespace NAMESPACE = new RedisNamespace("reporting");
    static final UUID PROVIDER = UUID.fromString("0193f5a0-0000-7000-8000-000000000001");

    @Test
    void theKeyCarriesTheScopeAndTheSortedParameters() {
        Map<String, @Nullable Object> parameters = new LinkedHashMap<>();
        parameters.put("to", LocalDate.parse("2026-12-26"));
        parameters.put("from", LocalDate.parse("2026-12-24"));

        assertThat(RedisReportCache.key(NAMESPACE, new ReportScope.Provider(PROVIDER), "revenue", parameters))
                .isEqualTo("reporting:report:revenue:provider=" + PROVIDER + ":from=2026-12-24&to=2026-12-26");
        assertThat(RedisReportCache.key(NAMESPACE, new ReportScope.Everyone(), "revenue", parameters))
                .isEqualTo("reporting:report:revenue:all:from=2026-12-24&to=2026-12-26");
    }

    /** Aynı istek tek anahtar; boş süzgeç anahtara girmez, anlar UTC ISO. */
    @Test
    void anEmptyParameterIsLeftOut() {
        Map<String, @Nullable Object> parameters = new HashMap<>();
        parameters.put("from", Instant.parse("2026-12-24T00:00:00Z"));
        parameters.put("status", null);
        parameters.put("size", 20);

        assertThat(RedisReportCache.key(NAMESPACE, new ReportScope.Provider(PROVIDER), "bookings", parameters))
                .isEqualTo("reporting:report:bookings:provider=" + PROVIDER + ":from=2026-12-24T00:00:00Z&size=20");
    }
}
