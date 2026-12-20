package com.reservation.platform.metrics;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.JobListener;

/**
 * Quartz işlerinin süresi ve sonucu (ADR-0062): {@code reservation.job.duration} histogramı (saniye), {@code job.name}
 * (işin anahtarı, ADR-0044'teki tanım) ve {@code job.outcome} ({@code success}, {@code failure}) öznitelikleriyle.
 * Zamanlayıcıya global dinleyici olarak takılır: iş sınıfı kendi ölçümünü yazmaz. Süre Quartz'ın ölçtüğü süredir
 * ({@link JobExecutionContext#getJobRunTime}). İşler saniyelerden dakikalara sürer: kovalar ona göre.
 */
public final class JobMetricsListener implements JobListener {

    public static final String INSTRUMENT = "reservation.job.duration";
    static final AttributeKey<String> JOB_NAME = AttributeKey.stringKey("job.name");
    static final AttributeKey<String> JOB_OUTCOME = AttributeKey.stringKey("job.outcome");
    static final String SUCCESS = "success";
    static final String FAILURE = "failure";
    private static final List<Double> BUCKETS = List.of(0.01, 0.05, 0.1, 0.5, 1.0, 5.0, 10.0, 30.0, 60.0, 300.0);

    private final DoubleHistogram duration;

    public JobMetricsListener(OpenTelemetry openTelemetry) {
        this.duration = openTelemetry
                .getMeter(JobMetricsListener.class.getPackageName())
                .histogramBuilder(INSTRUMENT)
                .setDescription("Quartz işleri: süre ve sonuç")
                .setUnit("s")
                .setExplicitBucketBoundariesAdvice(BUCKETS)
                .build();
    }

    @Override
    public String getName() {
        return "reservation-job-metrics";
    }

    @Override
    public void jobToBeExecuted(JobExecutionContext context) {}

    @Override
    public void jobExecutionVetoed(JobExecutionContext context) {}

    @Override
    public void jobWasExecuted(JobExecutionContext context, @Nullable JobExecutionException exception) {
        duration.record(
                context.getJobRunTime() / 1000.0,
                Attributes.of(
                        JOB_NAME,
                        context.getJobDetail().getKey().getName(),
                        JOB_OUTCOME,
                        exception == null ? SUCCESS : FAILURE));
    }
}
