package com.reservation.platform.tracing;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * İzlerin varsayılanları (ADR-0061). Beş projede aynı; servisin {@code application.yaml}'ı, ortam değişkeni ya da komut
 * satırı her zaman üstün gelir ({@code addLast}).
 *
 * <ul>
 *   <li><b>Nereye:</b> izler OTLP (HTTP) ile Collector'a gider. Adres ortamdan, OpenTelemetry'nin kendi değişkeniyle:
 *       {@code OTEL_EXPORTER_OTLP_ENDPOINT} (compose, Helm). Spring Boot onu {@code /v1/traces} ekleyerek izin adresine
 *       çevirir ({@code management.opentelemetry.tracing.export.otlp.endpoint}). {@code dev}'de varsayılan
 *       {@code http://localhost:4318/v1/traces}: {@code bootRun} host'ta, Collector compose'da. Adres yoksa exporter
 *       kurulmaz; izler yine üretilir (traceId loglarda ve hata yanıtında), dışarı gitmez.
 *   <li><b>Örnekleme:</b> ebeveyne göre oran ({@link ReservationSampler}). Kararı zincirin ilk servisi (gateway) verir,
 *       ötekiler {@code traceparent}'taki kararı izler: bir iz ya bütün servislerde vardır ya hiçbirinde. {@code dev}
 *       ve {@code test}'te her istek (1.0), profilsiz ve {@code prod}'da yüzde 10. Ortam başına değer Helm values'tan da
 *       gelebilir ({@code MANAGEMENT_TRACING_SAMPLING_PROBABILITY}).
 *   <li><b>Kaynak öznitelikleri:</b> {@code service.name} Spring Boot'ta {@code spring.application.name}'den;
 *       {@code service.namespace} ({@code reservation}) ve {@code deployment.environment.name} (etkin profil) buradan.
 *   <li><b>Log dışa aktarımı kapalı:</b> Boot'un OpenTelemetry modülü OTLP log exporter'ını da kurar ve aynı ortam
 *       değişkeni onu da açardı; loglar stdout'tan Collector'a gider (ADR-0059), iki kez gitmesin.
 * </ul>
 */
public final class TracingDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationTracingDefaults";
    static final String SAMPLING = ReservationTracingAutoConfiguration.SAMPLING;
    static final String ENDPOINT = ReservationTracingAutoConfiguration.TRACES_ENDPOINT;
    static final String DEV_ENDPOINT = "http://localhost:4318/v1/traces";
    static final String FULL_SAMPLING = "1.0";
    static final String PRODUCTION_SAMPLING = "0.1";
    static final String LOGS_EXPORT = "management.logging.export.otlp.enabled";
    static final String RESOURCE = "management.opentelemetry.resource-attributes";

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
        defaults.put(LOGS_EXPORT, false);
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
