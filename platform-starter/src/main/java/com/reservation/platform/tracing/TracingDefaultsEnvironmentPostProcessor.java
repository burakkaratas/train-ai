package com.reservation.platform.tracing;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * İzlerin varsayılanları (ADR-0056). Beş projede aynı; servisin {@code application.yaml}'ı, ortam değişkeni ya da komut
 * satırı her zaman üstün gelir ({@code addLast}).
 *
 * <ul>
 *   <li><b>Nereye:</b> izler OTLP (HTTP) ile Collector'a gider. Adres ortamdan, OpenTelemetry'nin kendi değişkeniyle:
 *       {@code OTEL_EXPORTER_OTLP_ENDPOINT} (compose, Helm). Spring Boot onu {@code /v1/traces} ekleyerek izin adresine
 *       çevirir. {@code dev}'de varsayılan {@code http://localhost:4318}: {@code bootRun} host'ta, Collector compose'da.
 *       Adres yoksa exporter kurulmaz; izler yine üretilir (traceId loglarda ve hata yanıtında), dışarı gitmez.
 *   <li><b>Örnekleme:</b> ebeveyne göre oran ({@code parent-based-trace-id-ratio}, Spring Boot'un varsayılanı). Kararı
 *       zincirin ilk servisi (gateway) verir, ötekiler {@code traceparent}'taki kararı izler: bir iz ya bütün servislerde
 *       vardır ya hiçbirinde. {@code dev} ve {@code test}'te her istek (1.0), profilsiz ve {@code prod}'da yüzde 10.
 *       Ortam başına değer Helm values'tan da gelebilir ({@code MANAGEMENT_TRACING_SAMPLING_PROBABILITY}).
 *   <li><b>Kaynak öznitelikleri:</b> {@code service.name} Spring Boot'ta {@code spring.application.name}'den;
 *       {@code service.namespace} ({@code reservation}) ve {@code deployment.environment.name} (etkin profil) buradan.
 *   <li><b>Metrik ve log dışa aktarımı kapalı:</b> starter ikisinin exporter'ını da getirir ve aynı ortam değişkeni
 *       ikisini de açardı. Metrikler step-06.4'ün (çekme mi, itme mi), loglar step-06.2'nin kararı (stdout ve Collector).
 *   <li><b>JDBC span'leri</b> (veritabanı olan serviste, datasource-micrometer): bağlantı ve sorgu span'i; sorgu metni
 *       OpenTelemetry'nin kuralıyla temizlenir (değerler {@code ?} olur), parametre değerleri yazılmaz (kişisel veri).
 *       {@code ResultSet}'in her satırı ayrı bir olay olmaz.
 * </ul>
 */
public final class TracingDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationTracingDefaults";
    static final String SAMPLING = "management.tracing.sampling.probability";
    static final String ENDPOINT = "management.opentelemetry.otlp.endpoint";
    static final String DEV_ENDPOINT = "http://localhost:4318";
    static final String FULL_SAMPLING = "1.0";
    static final String PRODUCTION_SAMPLING = "0.1";
    static final String METRICS_EXPORT = "management.otlp.metrics.export.enabled";
    static final String LOGS_EXPORT = "management.logging.export.otlp.enabled";
    static final String RESOURCE = "management.opentelemetry.resource-attributes";
    static final String JDBC_INCLUDES = "jdbc.includes";
    static final String JDBC_PARAMETER_VALUES = "jdbc.datasource-proxy.include-parameter-values";
    static final String JDBC_SANITIZE = "jdbc.opentelemetry.analysis.sanitize.enabled";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults(environment)));
    }

    static Map<String, Object> defaults(ConfigurableEnvironment environment) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        boolean everyRequest = environment.matchesProfiles(ReservationProfiles.DEV, ReservationProfiles.TEST);
        defaults.put(SAMPLING, everyRequest ? FULL_SAMPLING : PRODUCTION_SAMPLING);
        if (ReservationProfiles.isDev(environment)) {
            defaults.put(ENDPOINT, DEV_ENDPOINT);
        }
        defaults.put(RESOURCE + "[service.namespace]", "reservation");
        defaults.put(RESOURCE + "[deployment.environment.name]", environmentName(environment));
        defaults.put(METRICS_EXPORT, false);
        defaults.put(LOGS_EXPORT, false);
        defaults.put(JDBC_INCLUDES, "connection,query");
        defaults.put(JDBC_PARAMETER_VALUES, false);
        defaults.put(JDBC_SANITIZE, true);
        return defaults;
    }

    /**
     * Ortamın adı; profilsiz çalışma {@code prod} sayılır (ADR-0045). {@code bootRun}'da {@code dev} etkin değil,
     * varsayılan profildir (build-logic): {@code matchesProfiles} ikisine de bakar.
     */
    static String environmentName(ConfigurableEnvironment environment) {
        if (ReservationProfiles.isDev(environment)) {
            return ReservationProfiles.DEV;
        }
        if (environment.matchesProfiles(ReservationProfiles.TEST)) {
            return ReservationProfiles.TEST;
        }
        return ReservationProfiles.PROD;
    }
}
