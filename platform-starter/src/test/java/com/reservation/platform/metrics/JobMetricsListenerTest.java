package com.reservation.platform.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.HistogramPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.JobKey;

/** Quartz işinin süresi ve sonucu histogramda (ADR-0062). */
class JobMetricsListenerTest {

    private final InMemoryMetricReader reader = InMemoryMetricReader.create();
    private final OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();
    private final JobMetricsListener listener = new JobMetricsListener(openTelemetry);

    @Test
    void durationAndOutcomeAreRecordedPerJob() {
        listener.jobWasExecuted(execution("expired-hold-purge", 1500), null);
        listener.jobWasExecuted(execution("expired-hold-purge", 250), new JobExecutionException("boom"));

        MetricData metric = reader.collectAllMetrics().stream()
                .filter(data -> data.getName().equals(JobMetricsListener.INSTRUMENT))
                .findFirst()
                .orElseThrow();
        assertThat(metric.getUnit()).isEqualTo("s");
        List<HistogramPointData> points = List.copyOf(metric.getHistogramData().getPoints());
        assertThat(points)
                .hasSize(2)
                .allSatisfy(point -> assertThat(point.getAttributes().get(AttributeKey.stringKey("job.name")))
                        .isEqualTo("expired-hold-purge"));
        assertThat(points)
                .filteredOn(point -> "success".equals(point.getAttributes().get(AttributeKey.stringKey("job.outcome"))))
                .singleElement()
                .satisfies(point -> assertThat(point.getSum()).isEqualTo(1.5));
        assertThat(points)
                .filteredOn(point -> "failure".equals(point.getAttributes().get(AttributeKey.stringKey("job.outcome"))))
                .singleElement()
                .satisfies(point -> assertThat(point.getSum()).isEqualTo(0.25));
    }

    private static JobExecutionContext execution(String name, long runTimeMillis) {
        JobDetail detail = mock(JobDetail.class);
        when(detail.getKey()).thenReturn(JobKey.jobKey(name, "recurring"));
        JobExecutionContext context = mock(JobExecutionContext.class);
        when(context.getJobDetail()).thenReturn(detail);
        when(context.getJobRunTime()).thenReturn(runTimeMillis);
        return context;
    }
}
