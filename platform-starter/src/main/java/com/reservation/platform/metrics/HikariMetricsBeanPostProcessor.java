package com.reservation.platform.metrics;

import com.zaxxer.hikari.HikariDataSource;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.hikaricp.v3_0.HikariTelemetry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * HikariCP havuzunun metrikleri (ADR-0062): her {@link HikariDataSource} bean'ine OpenTelemetry'nin izleyici fabrikası
 * takılır: {@code db.client.connection.count{state}}, {@code .max}, {@code .min}, {@code .pending_requests}, {@code .wait_time},
 * {@code .use_time}, {@code .create_time}, {@code .timeouts}; havuz adı {@code db.client.connection.pool.name}. Süre
 * histogramlarının kovaları platformdan ({@link HistogramBucketAdvice#CONNECTION_SECONDS}, ADR-0073): enstrümantasyon
 * kova önermez, SDK'nın varsayılanı milisaniye içindir.
 *
 * <p>Başlatmadan <em>önce</em> ({@code postProcessBeforeInitialization}): HikariCP yapılandırmayı havuz ilk bağlantıyı
 * açınca mühürler, sonrası {@code IllegalStateException}. Bean bu noktada henüz kimseye verilmemiştir (Flyway ve JPA onu
 * sonra ister). Servisin kendi fabrikası varsa dokunulmaz. JDBC span sarmalayıcısı ({@code TracingDataSourceBeanPostProcessor})
 * başlatmadan sonra çalışır ve havuzu dıştan sarar; ikisi çakışmaz.
 */
public final class HikariMetricsBeanPostProcessor implements BeanPostProcessor {

    private final ObjectProvider<OpenTelemetry> openTelemetry;

    public HikariMetricsBeanPostProcessor(ObjectProvider<OpenTelemetry> openTelemetry) {
        this.openTelemetry = openTelemetry;
    }

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) {
        if (bean instanceof HikariDataSource pool && pool.getMetricsTrackerFactory() == null) {
            pool.setMetricsTrackerFactory(HikariTelemetry.create(HistogramBucketAdvice.withBuckets(
                            openTelemetry.getObject(), HistogramBucketAdvice.CONNECTION_SECONDS))
                    .createMetricsTrackerFactory());
        }
        return bean;
    }
}
