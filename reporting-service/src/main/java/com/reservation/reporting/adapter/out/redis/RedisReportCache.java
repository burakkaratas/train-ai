package com.reservation.reporting.adapter.out.redis;

import com.reservation.platform.redis.RedisNamespace;
import com.reservation.reporting.application.port.out.ReportCache;
import com.reservation.reporting.domain.ReportScope;
import java.time.Duration;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Raporların önbelleği Redis'te (ADR-0085): değer raporun JSON'u, süresi {@code reporting.cache.ttl} (30 s; okuma
 * modelinin tazeliğinden kısa, ADR-0078). Anahtar okunur biçimde:
 *
 * <pre>{@code
 * reporting:report:revenue:provider=0193...:from=2026-12-24&to=2026-12-26
 * reporting:report:revenue:all:from=2026-12-24&to=2026-12-26                  // yönetici, bütün sağlayıcılar
 * }</pre>
 *
 * <p>Parametreler adlarına göre sıralı (aynı rapor tek anahtar), değer {@code toString} (tarihler ISO). Redis'in hatası
 * (ulaşılamıyor, devre açık) ıskalamadır: rapor okuma modelinden gelir. Okunamayan değer (sürümler arası biçim
 * değişikliği) de ıskalamadır ve üstüne yazılır.
 */
@Component
class RedisReportCache implements ReportCache {

    private static final Logger LOG = LoggerFactory.getLogger(RedisReportCache.class);

    private final StringRedisTemplate redis;
    private final RedisNamespace namespace;
    private final JsonMapper json;
    private final Duration ttl;

    RedisReportCache(
            StringRedisTemplate redis,
            RedisNamespace namespace,
            JsonMapper json,
            @Value("${reporting.cache.ttl:30s}") Duration ttl) {
        this.redis = redis;
        this.namespace = namespace;
        this.json = json;
        this.ttl = ttl;
    }

    @Override
    public <T> T get(
            ReportScope scope,
            String report,
            Map<String, @Nullable Object> parameters,
            Class<T> type,
            Supplier<T> load) {
        String key = key(namespace, scope, report, parameters);
        T cached = read(key, type);
        if (cached != null) {
            return cached;
        }
        T loaded = load.get();
        write(key, loaded);
        return loaded;
    }

    /** Kapsamın anahtardaki adı: sağlayıcının kimliği ya da yöneticinin bütün sağlayıcıları. */
    static String key(
            RedisNamespace namespace, ReportScope scope, String report, Map<String, @Nullable Object> parameters) {
        String owner = switch (scope) {
            case ReportScope.Provider provider -> "provider=" + provider.providerId();
            case ReportScope.Everyone _ -> "all";
        };
        StringJoiner query = new StringJoiner("&");
        new TreeMap<>(parameters).forEach((name, value) -> {
            if (value != null) {
                query.add(name + "=" + value);
            }
        });
        return namespace.key("report", report, owner, query.toString());
    }

    private <T> @Nullable T read(String key, Class<T> type) {
        String value;
        try {
            value = redis.opsForValue().get(key);
        } catch (DataAccessException unavailable) {
            LOG.debug("Report cache not read, the report comes from the read model", unavailable);
            return null;
        }
        if (value == null) {
            return null;
        }
        try {
            return json.readValue(value, type);
        } catch (JacksonException unreadable) {
            LOG.warn("Cached report {} unreadable, computed again ({})", key, unreadable.getOriginalMessage());
            return null;
        }
    }

    private void write(String key, Object report) {
        try {
            redis.opsForValue().set(key, json.writeValueAsString(report), ttl);
        } catch (DataAccessException unavailable) {
            LOG.debug("Report not written to the cache", unavailable);
        }
    }
}
