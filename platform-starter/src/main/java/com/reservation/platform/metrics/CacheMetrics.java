package com.reservation.platform.metrics;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.Meter;
import io.opentelemetry.api.metrics.ObservableLongCounter;
import io.opentelemetry.api.metrics.ObservableLongGauge;

/**
 * Caffeine önbelleğinin metrikleri (ADR-0062; ADR-0027'nin ölçümü): {@code reservation.cache.requests{cache.name, cache.result}}
 * gözlemlenen sayacı (isabet ve kaçırma, {@code recordStats} açık olmalı) ve {@code reservation.cache.size{cache.name}}
 * gözlemlenen ölçeri. Gözlemlenen: değer önbelleğin kendi sayaçlarından her toplamada okunur, her erişimde ayrıca
 * sayılmaz. {@link #close()} gözlemcileri kaldırır (bağlam kapanınca).
 */
public final class CacheMetrics implements AutoCloseable {

    public static final String REQUESTS = "reservation.cache.requests";
    public static final String SIZE = "reservation.cache.size";
    static final AttributeKey<String> CACHE_NAME = AttributeKey.stringKey("cache.name");
    static final AttributeKey<String> CACHE_RESULT = AttributeKey.stringKey("cache.result");

    private final ObservableLongCounter requestCounter;
    private final ObservableLongGauge sizeGauge;

    private CacheMetrics(ObservableLongCounter requestCounter, ObservableLongGauge sizeGauge) {
        this.requestCounter = requestCounter;
        this.sizeGauge = sizeGauge;
    }

    public static CacheMetrics observe(OpenTelemetry openTelemetry, String name, Cache<?, ?> cache) {
        Meter meter = openTelemetry.getMeter(CacheMetrics.class.getPackageName());
        Attributes hit = Attributes.of(CACHE_NAME, name, CACHE_RESULT, "hit");
        Attributes miss = Attributes.of(CACHE_NAME, name, CACHE_RESULT, "miss");
        Attributes named = Attributes.of(CACHE_NAME, name);
        ObservableLongCounter requestCounter = meter.counterBuilder(REQUESTS)
                .setDescription("Önbellek okumaları: isabet ve kaçırma")
                .setUnit("{request}")
                .buildWithCallback(measurement -> {
                    CacheStats stats = cache.stats();
                    measurement.record(stats.hitCount(), hit);
                    measurement.record(stats.missCount(), miss);
                });
        ObservableLongGauge sizeGauge = meter.gaugeBuilder(SIZE)
                .ofLongs()
                .setDescription("Önbellekteki girdi sayısı")
                .setUnit("{entry}")
                .buildWithCallback(measurement -> measurement.record(cache.estimatedSize(), named));
        return new CacheMetrics(requestCounter, sizeGauge);
    }

    @Override
    public void close() {
        requestCounter.close();
        sizeGauge.close();
    }
}
