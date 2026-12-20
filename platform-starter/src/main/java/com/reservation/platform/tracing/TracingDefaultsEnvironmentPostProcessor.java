package com.reservation.platform.tracing;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * İzlerin ve metriklerin varsayılanları (ADR-0061, ADR-0062). Beş projede aynı; servisin {@code application.yaml}'ı, ortam değişkeni ya da komut
 * satırı her zaman üstün gelir ({@code addLast}).
 *
 * <ul>
 *   <li><b>Nereye:</b> izler OTLP (HTTP) ile Collector'a gider. Adres ortamdan, OpenTelemetry'nin kendi değişkeniyle:
 *       {@code OTEL_EXPORTER_OTLP_ENDPOINT} (compose, Helm). Spring Boot onu {@code /v1/traces} ekleyerek izin adresine
 *       çevirir ({@code management.opentelemetry.tracing.export.otlp.endpoint}). {@code dev}'de varsayılan
 *       {@code http://localhost:4318/v1/traces}: {@code bootRun} host'ta, Collector compose'da. Adres yoksa exporter
 *       kurulmaz; izler yine üretilir (traceId loglarda ve hata yanıtında), dışarı gitmez.
 *   <li><b>Metrikler de aynı adrese:</b> Boot {@code OTEL_EXPORTER_OTLP_ENDPOINT}'i yalnızca iz ve log adreslerine çevirir;
 *       metriğin adresi ({@code management.opentelemetry.metrics.export.otlp.endpoint}) buradan, aynı değişkenden
 *       {@code /v1/metrics} eklenerek türetilir; {@code dev}'de {@code http://localhost:4318/v1/metrics}.
 *   <li><b>Örnekleme:</b> ebeveyne göre oran ({@link ReservationSampler}). Kararı zincirin ilk servisi (gateway) verir,
 *       ötekiler {@code traceparent}'taki kararı izler: bir iz ya bütün servislerde vardır ya hiçbirinde. {@code dev}
 *       ve {@code test}'te her istek (1.0), profilsiz ve {@code prod}'da yüzde 10. Ortam başına değer Helm values'tan da
 *       gelebilir ({@code MANAGEMENT_TRACING_SAMPLING_PROBABILITY}).
 *   <li><b>Kaynak öznitelikleri:</b> {@code service.name} Spring Boot'ta {@code spring.application.name}'den;
 *       {@code service.namespace} ({@code reservation}) ve {@code deployment.environment.name} (etkin profil) buradan.
 *       {@code service.instance.id} de buradan: {@code HOSTNAME} (konteynerde pod ya da konteyner adı), yoksa rastgele UUID;
 *       Prometheus'un OTLP alıcısı {@code instance} etiketini ondan üretir, kimlik olmasaydı kopyalar çakışırdı.
 *   <li><b>Log dışa aktarımı kapalı:</b> Boot'un OpenTelemetry modülü OTLP log exporter'ını da kurar ve aynı ortam
 *       değişkeni onu da açardı; loglar stdout'tan Collector'a gider (ADR-0059), iki kez gitmesin.
 * </ul>
 */
public final class TracingDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationTracingDefaults";
    static final String SAMPLING = ReservationTracingAutoConfiguration.SAMPLING;
    static final String ENDPOINT = ReservationTracingAutoConfiguration.TRACES_ENDPOINT;
    static final String DEV_ENDPOINT = "http://localhost:4318/v1/traces";
    static final String METRICS_ENDPOINT = "management.opentelemetry.metrics.export.otlp.endpoint";
    static final String DEV_METRICS_ENDPOINT = "http://localhost:4318/v1/metrics";
    static final String OTLP_ENDPOINT_VARIABLE = "OTEL_EXPORTER_OTLP_ENDPOINT";
    static final String HOSTNAME_VARIABLE = "HOSTNAME";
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
            defaults.put(METRICS_ENDPOINT, DEV_METRICS_ENDPOINT);
        }
        String otlp = environment.getProperty(OTLP_ENDPOINT_VARIABLE);
        if (otlp != null && !otlp.isBlank()) {
            defaults.put(METRICS_ENDPOINT, otlp.endsWith("/") ? otlp + "v1/metrics" : otlp + "/v1/metrics");
        }
        defaults.put(RESOURCE + "[service.namespace]", "reservation");
        defaults.put(RESOURCE + "[deployment.environment.name]", environmentName(environment));
        defaults.put(RESOURCE + "[service.instance.id]", instanceId(environment));
        defaults.put(LOGS_EXPORT, false);
        return defaults;
    }

    /** Kopyanın kimliği: konteynerin ya da pod'un adı ({@code HOSTNAME}), yoksa süreç başına rastgele. */
    static String instanceId(ConfigurableEnvironment environment) {
        String hostname = environment.getProperty(HOSTNAME_VARIABLE);
        return hostname != null && !hostname.isBlank()
                ? hostname
                : java.util.UUID.randomUUID().toString();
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
