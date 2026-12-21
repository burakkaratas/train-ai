package com.reservation.platform.tracing;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.jdbc.datasource.JdbcTelemetry;
import io.opentelemetry.instrumentation.jdbc.datasource.OpenTelemetryDataSource;
import java.util.function.Supplier;
import javax.sql.DataSource;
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

    /**
     * Stable Value (JEP 502, önizleme; ADR-0065): ilk {@code get}'te bir kez kurulur, sonra sabittir. Eskiden
     * {@code volatile} alan ve "null ise kur" dalıydı; iki {@code DataSource} aynı anda gelse iki kez kurulabilirdi. Stable
     * supplier bunu tek seferlik ve thread-güvenli yapar; JIT de değeri sabit olarak katlayabilir.
     */
    private final Supplier<JdbcTelemetry> telemetry;

    TracingDataSourceBeanPostProcessor(ObjectProvider<OpenTelemetry> openTelemetry) {
        this.telemetry = StableValue.supplier(() -> JdbcTelemetry.builder(openTelemetry.getObject())
                .setDataSourceInstrumenterEnabled(false)
                .setQuerySanitizationEnabled(true)
                .setCaptureQueryParameters(false)
                .build());
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof DataSource dataSource && !(bean instanceof OpenTelemetryDataSource)) {
            return telemetry.get().wrap(dataSource);
        }
        return bean;
    }
}
