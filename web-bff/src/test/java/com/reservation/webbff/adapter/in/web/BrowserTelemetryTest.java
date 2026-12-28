package com.reservation.webbff.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.reservation.webbff.adapter.in.web.TelemetryRequest.BrowserError;
import com.reservation.webbff.adapter.in.web.TelemetryRequest.Vital;
import com.reservation.webbff.adapter.in.web.TelemetryRequest.VitalName;
import com.reservation.webbff.adapter.in.web.TelemetryRequest.WebApp;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.HistogramPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Tarayıcı ölçümleri metriğe (ADR-0100): birim, öznitelik ve eşiklerin kova sınırı olması. */
class BrowserTelemetryTest {

    private final InMemoryMetricReader reader = InMemoryMetricReader.create();
    private final BrowserTelemetry telemetry = new BrowserTelemetry(OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build());

    @Test
    void durationsAreSecondsWithTheAppAndTheVital() {
        telemetry.record(request(List.of(new Vital(VitalName.LCP, 1500), new Vital(VitalName.INP, 200)), List.of()));

        assertThat(points(BrowserTelemetry.DURATION))
                .extracting(HistogramPointData::getAttributes, HistogramPointData::getSum)
                .containsExactlyInAnyOrder(tuple(vital("lcp"), 1.5), tuple(vital("inp"), 0.2));
        assertThat(points(BrowserTelemetry.DURATION))
                .allSatisfy(point -> assertThat(point.getBoundaries())
                        .as("Web Vitals eşikleri kova sınırı")
                        .contains(0.2, 0.5, 0.8, 1.8, 2.5, 3.0, 4.0));
    }

    @Test
    void layoutShiftHasNoUnitAndItsOwnInstrument() {
        telemetry.record(request(List.of(new Vital(VitalName.CLS, 0.08)), List.of()));

        assertThat(metrics()).containsOnlyKeys(BrowserTelemetry.LAYOUT_SHIFT);
        assertThat(points(BrowserTelemetry.LAYOUT_SHIFT)).singleElement().satisfies(point -> {
            assertThat(point.getSum()).isEqualTo(0.08);
            assertThat(point.getAttributes()).isEqualTo(Attributes.of(BrowserTelemetry.APP, "provider"));
            assertThat(point.getBoundaries()).contains(0.1, 0.25);
        });
    }

    @Test
    void errorsAreCountedWithoutTheirText() {
        var error = new BrowserError("TypeError", "x is not a function", "/bookings/$bookingId", null);

        telemetry.record(request(List.of(), List.of(error, error)));

        assertThat(metrics().get(BrowserTelemetry.ERRORS))
                .isNotNull()
                .satisfies(metric -> assertThat(metric.getLongSumData().getPoints())
                        .singleElement()
                        .satisfies(point -> {
                            assertThat(point.getValue()).isEqualTo(2);
                            assertThat(point.getAttributes())
                                    .isEqualTo(Attributes.of(BrowserTelemetry.APP, "provider"));
                        }));
    }

    private static TelemetryRequest request(List<Vital> vitals, List<BrowserError> errors) {
        return new TelemetryRequest(WebApp.PROVIDER, vitals, errors);
    }

    private static Attributes vital(String name) {
        return Attributes.of(BrowserTelemetry.APP, "provider", BrowserTelemetry.VITAL, name);
    }

    private Map<String, MetricData> metrics() {
        return reader.collectAllMetrics().stream().collect(Collectors.toMap(MetricData::getName, Function.identity()));
    }

    private List<HistogramPointData> points(String instrument) {
        return metrics().values().stream()
                .filter(metric -> metric.getName().equals(instrument))
                .flatMap(metric -> metric.getHistogramData().getPoints().stream())
                .toList();
    }
}
