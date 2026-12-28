package com.reservation.webbff.adapter.in.web;

import com.reservation.webbff.adapter.in.web.TelemetryRequest.BrowserError;
import com.reservation.webbff.adapter.in.web.TelemetryRequest.Vital;
import com.reservation.webbff.adapter.in.web.TelemetryRequest.VitalName;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Tarayıcının ölçümlerini servisin kendi metriklerine ve loguna çevirir (ADR-0100). Süreler
 * {@code reservation.web.vital.duration} (saniye), CLS {@code reservation.web.layout_shift} (birimsiz), hatalar
 * {@code reservation.web.errors}; öznitelikler yalnızca uygulama ve ölçüm adı (kapalı küme). Hatanın kendisi logda.
 *
 * <p>Kovalar Web Vitals'ın "iyi" ve "zayıf" eşiklerini sınır olarak taşır (LCP 2,5/4 s, INP 0,2/0,5 s, FCP 1,8/3 s, TTFB
 * 0,8/1,8 s, CLS 0,1/0,25): "iyi" oranı kovadan kestirimsiz okunur.
 */
@Component
class BrowserTelemetry {

    static final String DURATION = "reservation.web.vital.duration";
    static final String LAYOUT_SHIFT = "reservation.web.layout_shift";
    static final String ERRORS = "reservation.web.errors";
    static final AttributeKey<String> APP = AttributeKey.stringKey("web.app");
    static final AttributeKey<String> VITAL = AttributeKey.stringKey("web.vital");

    private static final Logger LOG = LoggerFactory.getLogger(BrowserTelemetry.class);
    private static final double MILLIS_PER_SECOND = 1000.0;
    private static final List<Double> SECONDS =
            List.of(0.05, 0.1, 0.2, 0.3, 0.5, 0.8, 1.2, 1.8, 2.5, 3.0, 4.0, 6.0, 10.0, 30.0);
    private static final List<Double> SHIFTS = List.of(0.01, 0.05, 0.1, 0.15, 0.25, 0.5, 1.0);

    private final DoubleHistogram vitalSeconds;
    private final DoubleHistogram layoutShift;
    private final LongCounter errorCount;

    BrowserTelemetry(OpenTelemetry openTelemetry) {
        Meter meter = openTelemetry.getMeter(BrowserTelemetry.class.getPackageName());
        this.vitalSeconds = meter.histogramBuilder(DURATION)
                .setDescription("Web Vitals süreleri: LCP, INP, FCP, TTFB (tarayıcıda ölçülen)")
                .setUnit("s")
                .setExplicitBucketBoundariesAdvice(SECONDS)
                .build();
        this.layoutShift = meter.histogramBuilder(LAYOUT_SHIFT)
                .setDescription("Web Vitals CLS: sayfanın kayması (birimsiz)")
                .setUnit("1")
                .setExplicitBucketBoundariesAdvice(SHIFTS)
                .build();
        this.errorCount = meter.counterBuilder(ERRORS)
                .setDescription("Tarayıcıda yakalanmamış JavaScript hataları")
                .setUnit("{error}")
                .build();
    }

    void record(TelemetryRequest request) {
        String app = lower(request.app());
        request.vitals().forEach(vital -> record(app, vital));
        request.errors().forEach(error -> record(app, error));
    }

    private void record(String app, Vital vital) {
        if (vital.name() == VitalName.CLS) {
            layoutShift.record(vital.value(), Attributes.of(APP, app));
        } else {
            vitalSeconds.record(vital.value() / MILLIS_PER_SECOND, Attributes.of(APP, app, VITAL, lower(vital.name())));
        }
    }

    private void record(String app, BrowserError error) {
        errorCount.add(1, Attributes.of(APP, app));
        LOG.atWarn()
                .addKeyValue("event.action", "web.error")
                .addKeyValue("web.app", app)
                .addKeyValue("web.page", error.page())
                .addKeyValue("error.type", error.type())
                .addKeyValue("error.message", error.message())
                .addKeyValue("error.stack_trace", error.stack())
                .log("Tarayıcıda yakalanmamış hata");
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
