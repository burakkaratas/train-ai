package com.reservation.platform.metrics;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.exporter.otlp.http.metrics.OtlpHttpMetricExporter;
import io.opentelemetry.instrumentation.runtimetelemetry.RuntimeTelemetry;
import io.opentelemetry.sdk.metrics.InstrumentSelector;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.SdkMeterProviderBuilder;
import io.opentelemetry.sdk.metrics.View;
import io.opentelemetry.sdk.metrics.export.CardinalityLimitSelector;
import io.opentelemetry.sdk.metrics.export.MetricReader;
import io.opentelemetry.sdk.metrics.export.PeriodicMetricReader;
import io.opentelemetry.sdk.resources.Resource;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.opentelemetry.autoconfigure.ConditionalOnEnabledOpenTelemetry;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Metrikler, OpenTelemetry SDK ile (ADR-0062). Boot'un {@code OpenTelemetry} bean'i {@code ObjectProvider<SdkMeterProvider>}'ı
 * da okur; sağlayıcı buradan gelir. Enstrümantasyon modülleri (Spring MVC, {@code RestClient}, JDBC) bir {@code MeterProvider}
 * bulunca kendi metriklerini üretir: {@code http.server.request.duration}, {@code http.client.request.duration},
 * {@code db.client.operation.duration}; kod değişmez.
 *
 * <ul>
 *   <li><b>Dışa aktarım:</b> OTLP/HTTP ile Collector'a, aralıklı ({@link PeriodicMetricReader}); Collector LGTM'in
 *       Prometheus'unun OTLP alıcısına iletir. Adres {@code management.opentelemetry.metrics.export.otlp.endpoint}
 *       ({@code TracingDefaultsEnvironmentPostProcessor} onu {@code OTEL_EXPORTER_OTLP_ENDPOINT}'ten türetir), yoksa ortak
 *       adres + {@code /v1/metrics}; ikisi de yoksa okuyucu kurulmaz: metrikler bellekte toplanır, dışarı gitmez (test).
 *       Testin bellek okuyucusu gibi ek {@link MetricReader} bean'leri de bağlanır.
 *   <li><b>Öznitelik süzgeci:</b> her enstrümana bir {@code View}: kimlik ya da hassas ad taşıyan anahtar noktadan düşer
 *       ({@link MetricAttributes}). Kova sınırları enstrümantasyonun kendi önerisinden gelir (HTTP ve JDBC: 5 ms'den 10 s'ye
 *       SLO kovaları); ek bir histogram view'ı aynı enstrümana ikinci bir akış açardı.
 *   <li><b>Kardinalite:</b> okuyucu başına enstrüman başına en çok {@value #CARDINALITY_LIMIT} nokta; sonrası tek bir
 *       taşma noktasında ({@code otel.metric.overflow}) toplanır, seri patlaması Prometheus'a varmaz.
 *   <li><b>Exemplar:</b> SDK varsayılanı ({@code traceBased}): örneklenen bir izin içinde kaydedilen ölçüm kovaya iz
 *       kimliğini yazar; Grafana noktadan Tempo'ya gider.
 *   <li><b>Platformun ölçümleri:</b> JVM ({@link RuntimeTelemetry}), HikariCP havuzu ({@link HikariMetricsBeanPostProcessor}),
 *       Quartz işleri ({@link JobMetricsListener}), log olayları ({@link LogEventMetrics}); önbellek
 *       ({@link CacheMetrics}) hata kataloğunun yapılandırmasında.
 * </ul>
 */
@AutoConfiguration(after = OpenTelemetrySdkAutoConfiguration.class)
@ConditionalOnEnabledOpenTelemetry
public final class ReservationMetricsAutoConfiguration {

    static final String METRICS_ENDPOINT = "management.opentelemetry.metrics.export.otlp.endpoint";
    static final String COMMON_ENDPOINT = "management.opentelemetry.otlp.endpoint";
    static final String EXPORT_INTERVAL = "management.opentelemetry.metrics.export.interval";
    static final Duration DEFAULT_EXPORT_INTERVAL = Duration.ofSeconds(15);
    static final int CARDINALITY_LIMIT = 2000;

    @Bean
    @ConditionalOnMissingBean
    SdkMeterProvider reservationMeterProvider(
            Resource resource, Environment environment, ObjectProvider<MetricReader> readers) {
        SdkMeterProviderBuilder builder = SdkMeterProvider.builder()
                .setResource(resource)
                .registerView(
                        InstrumentSelector.builder().setName("*").build(),
                        View.builder()
                                .setAttributeFilter(MetricAttributes::isAllowedKey)
                                .build());
        CardinalityLimitSelector limit = instrumentType -> CARDINALITY_LIMIT;
        String endpoint = metricsEndpoint(environment);
        if (endpoint != null) {
            builder.registerMetricReader(
                    PeriodicMetricReader.builder(OtlpHttpMetricExporter.builder()
                                    .setEndpoint(endpoint)
                                    .setCompression("gzip")
                                    .build())
                            .setInterval(
                                    environment.getProperty(EXPORT_INTERVAL, Duration.class, DEFAULT_EXPORT_INTERVAL))
                            .build(),
                    limit);
        }
        readers.orderedStream().forEach(reader -> builder.registerMetricReader(reader, limit));
        return builder.build();
    }

    /** Metriğin adresi: kendi ayarı, yoksa ortak OTLP adresine {@code /v1/metrics} eklenir; ikisi de yoksa yok. */
    static @Nullable String metricsEndpoint(Environment environment) {
        String metrics = environment.getProperty(METRICS_ENDPOINT);
        if (metrics != null && !metrics.isBlank()) {
            return metrics;
        }
        String common = environment.getProperty(COMMON_ENDPOINT);
        if (common == null || common.isBlank()) {
            return null;
        }
        return common.endsWith("/") ? common + "v1/metrics" : common + "/v1/metrics";
    }

    /** JVM: bellek havuzları, GC, thread, CPU, sınıf, tampon (JMX); bağlam kapanınca gözlemciler kaldırılır. */
    @Bean(destroyMethod = "close")
    RuntimeTelemetry reservationRuntimeTelemetry(OpenTelemetry openTelemetry) {
        return RuntimeTelemetry.create(openTelemetry);
    }

    @Bean
    LogEventMetrics reservationLogEventMetrics(OpenTelemetry openTelemetry) {
        return LogEventMetrics.attach(openTelemetry);
    }

    /** Veritabanı olan serviste: havuzun durumu ({@code db.client.connection.*}). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(
            name = {
                "com.zaxxer.hikari.HikariDataSource",
                "io.opentelemetry.instrumentation.hikaricp.v3_0.HikariTelemetry"
            })
    static final class Hikari {

        @Bean
        static HikariMetricsBeanPostProcessor reservationHikariMetricsBeanPostProcessor(
                ObjectProvider<OpenTelemetry> openTelemetry) {
            return new HikariMetricsBeanPostProcessor(openTelemetry);
        }
    }

    /** Quartz olan serviste: her işin süresi ve sonucu (ADR-0044). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(
            name = {
                "org.quartz.Scheduler",
                "org.springframework.boot.quartz.autoconfigure.SchedulerFactoryBeanCustomizer"
            })
    static final class Quartz {

        @Bean
        org.springframework.boot.quartz.autoconfigure.SchedulerFactoryBeanCustomizer reservationJobMetrics(
                OpenTelemetry openTelemetry) {
            return factory -> factory.setGlobalJobListeners(new JobMetricsListener(openTelemetry));
        }
    }
}
