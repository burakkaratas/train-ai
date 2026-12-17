package com.reservation.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class LoggingDefaultsEnvironmentPostProcessorTest {

    private static final String FORMAT = "logging.structured.format.console";

    private final LoggingDefaultsEnvironmentPostProcessor postProcessor = new LoggingDefaultsEnvironmentPostProcessor();

    @Test
    void consoleIsEcsJsonByDefault() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(FORMAT)).isEqualTo("ecs");
        assertThat(environment.getProperty("logging.structured.json.rename[traceId]"))
                .isEqualTo("trace.id");
    }

    /** bootRun: build-logic spring.profiles.default=local verir; başka profil seçilmemişse geçerli olan odur. */
    @Test
    void localDefaultProfileKeepsReadableLines() {
        var environment = new StandardEnvironment();
        environment.setDefaultProfiles("local");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(FORMAT)).isNull();
    }

    /** Geliştirici yerelde JSON'u açarsa (--logging.structured.format.console=ecs) alan adları üretimdekiyle aynı. */
    @Test
    void jsonTurnedOnLocallyHasTheSameFields() {
        var environment = new StandardEnvironment();
        environment.setDefaultProfiles("local");
        environment.getPropertySources().addFirst(new MapPropertySource("commandLine", Map.of(FORMAT, "ecs")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(FORMAT)).isEqualTo("ecs");
        assertThat(environment.getProperty("logging.structured.json.rename[traceId]"))
                .isEqualTo("trace.id");
        assertThat(environment.getProperty("logging.structured.json.stack-trace.root"))
                .isEqualTo("first");
    }

    /** bootRun'da başka bir profil seçilirse varsayılan profil devreden çıkar; log JSON olur. */
    @Test
    void activeProfileReplacesTheLocalDefault() {
        var environment = new StandardEnvironment();
        environment.setDefaultProfiles("local");
        environment.setActiveProfiles("docker");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(FORMAT)).isEqualTo("ecs");
    }

    @Test
    void anyOtherSourceWins() {
        var environment = new StandardEnvironment();
        // Ör. LOGGING_STRUCTURED_FORMAT_CONSOLE=logstash ortam değişkeni.
        environment.getPropertySources().addFirst(new MapPropertySource("env", Map.of(FORMAT, "logstash")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(FORMAT)).isEqualTo("logstash");
    }
}
