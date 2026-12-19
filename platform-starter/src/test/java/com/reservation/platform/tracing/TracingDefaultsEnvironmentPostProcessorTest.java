package com.reservation.platform.tracing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class TracingDefaultsEnvironmentPostProcessorTest {

    private static final String SAMPLING = "management.tracing.sampling.probability";
    private static final String ENDPOINT = "management.opentelemetry.otlp.endpoint";
    private static final String ENVIRONMENT =
            "management.opentelemetry.resource-attributes[deployment.environment.name]";

    private final TracingDefaultsEnvironmentPostProcessor postProcessor = new TracingDefaultsEnvironmentPostProcessor();

    /** Profilsiz çalışma prod kadar sıkı: yüzde 10, adres ortamdan gelmezse dışarı iz gitmez. */
    @Test
    void withoutAProfileTenPercentAndNoEndpoint() {
        var environment = processed();

        assertThat(environment.getProperty(SAMPLING)).isEqualTo("0.1");
        assertThat(environment.getProperty(ENDPOINT)).isNull();
        assertThat(environment.getProperty(ENVIRONMENT)).isEqualTo("prod");
    }

    @Test
    void prodSamplesTenPercent() {
        var environment = processed("prod");

        assertThat(environment.getProperty(SAMPLING)).isEqualTo("0.1");
        assertThat(environment.getProperty(ENVIRONMENT)).isEqualTo("prod");
    }

    /** CI'daki imaj, smoke ve kind: her istek izlenir, iz doğrulaması rastlantıya kalmaz. Adres compose'dan, Helm'den. */
    @Test
    void testSamplesEveryRequest() {
        var environment = processed("test");

        assertThat(environment.getProperty(SAMPLING)).isEqualTo("1.0");
        assertThat(environment.getProperty(ENDPOINT)).isNull();
        assertThat(environment.getProperty(ENVIRONMENT)).isEqualTo("test");
    }

    /** bootRun: dev varsayılan profil; Collector compose'da, host'un 4318 portunda. */
    @Test
    void devSendsEveryRequestToTheLocalCollector() {
        var environment = new StandardEnvironment();
        environment.setDefaultProfiles("dev");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(SAMPLING)).isEqualTo("1.0");
        assertThat(environment.getProperty(ENDPOINT)).isEqualTo("http://localhost:4318");
        assertThat(environment.getProperty(ENVIRONMENT)).isEqualTo("dev");
    }

    /** Starter metrik ve log exporter'ını da getirir; OTEL_EXPORTER_OTLP_ENDPOINT ikisini de açmasın. */
    @Test
    void metricsAndLogsAreNotExported() {
        var environment = processed("test");

        assertThat(environment.getProperty("management.otlp.metrics.export.enabled"))
                .isEqualTo("false");
        assertThat(environment.getProperty("management.logging.export.otlp.enabled"))
                .isEqualTo("false");
    }

    /** Sorgunun parametre değerleri (e-posta, tutar, kimlik) span'e yazılmaz; metni temizlenir. */
    @Test
    void jdbcSpansCarryNoParameterValues() {
        var environment = processed();

        assertThat(environment.getProperty("jdbc.datasource-proxy.include-parameter-values"))
                .isEqualTo("false");
        assertThat(environment.getProperty("jdbc.opentelemetry.analysis.sanitize.enabled"))
                .isEqualTo("true");
        assertThat(environment.getProperty("jdbc.includes")).isEqualTo("connection,query");
        assertThat(environment.getProperty("management.opentelemetry.resource-attributes[service.namespace]"))
                .isEqualTo("reservation");
    }

    /** Ortam başına oran Helm values'tan: ortam değişkeni platformun varsayılanından üstün. */
    @Test
    void anyOtherSourceWins() {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles("prod");
        environment.getPropertySources().addFirst(new MapPropertySource("env", Map.of(SAMPLING, "0.25")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(SAMPLING)).isEqualTo("0.25");
    }

    private StandardEnvironment processed(String... profiles) {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles(profiles);
        postProcessor.postProcessEnvironment(environment, new SpringApplication());
        return environment;
    }
}
