package com.reservation.platform.tracing;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.jdbc.datasource.JdbcTelemetry;
import io.opentelemetry.instrumentation.jdbc.datasource.OpenTelemetryDataSource;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Her {@link DataSource} bean'ini OpenTelemetry'nin JDBC enstrümantasyonuyla sarar (ADR-0061): sorgu başına bir
 * {@code CLIENT} span ({@code db.system.name}, {@code db.namespace}, temizlenmiş {@code db.query.text}; parametre değeri
 * yazılmaz). Bağlantı alma ({@code getConnection}) span'i kapalı: Hikari havuzundan alma milisaniye altı, iz kalabalığı.
 *
 * <p>Sarmalayıcı {@code java.sql.Wrapper}'ı uygular; Spring Boot'un {@code DataSourceUnwrapper}'ı Hikari'ye özgü ayar ve
 * sağlık denetimi için içteki {@code HikariDataSource}'a yine ulaşır. {@link OpenTelemetry} tembel alınır: bu sınıf bir
 * {@code BeanPostProcessor} olarak erken kurulur, SDK bean'i ise normal zamanında.
 */
final class TracingDataSourceBeanPostProcessor implements BeanPostProcessor {

    private final ObjectProvider<OpenTelemetry> openTelemetry;
    private volatile @Nullable JdbcTelemetry telemetry;

    TracingDataSourceBeanPostProcessor(ObjectProvider<OpenTelemetry> openTelemetry) {
        this.openTelemetry = openTelemetry;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource dataSource && !(bean instanceof OpenTelemetryDataSource)) {
            return telemetry().wrap(dataSource);
        }
        return bean;
    }

    private JdbcTelemetry telemetry() {
        JdbcTelemetry current = telemetry;
        if (current == null) {
            current = JdbcTelemetry.builder(openTelemetry.getObject())
                    .setDataSourceInstrumenterEnabled(false)
                    .setQuerySanitizationEnabled(true)
                    .setCaptureQueryParameters(false)
                    .build();
            telemetry = current;
        }
        return current;
    }
}
