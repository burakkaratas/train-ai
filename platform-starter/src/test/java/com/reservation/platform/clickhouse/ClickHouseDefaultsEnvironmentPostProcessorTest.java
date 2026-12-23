package com.reservation.platform.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class ClickHouseDefaultsEnvironmentPostProcessorTest {

    private final ClickHouseDefaultsEnvironmentPostProcessor postProcessor =
            new ClickHouseDefaultsEnvironmentPostProcessor();

    private static StandardEnvironment withDatabase(Map<String, Object> more) {
        var environment = new StandardEnvironment();
        Map<String, Object> application = new HashMap<>(more);
        application.put(ClickHouseDefaultsEnvironmentPostProcessor.DATABASE, "reporting");
        environment.getPropertySources().addFirst(new MapPropertySource("application", application));
        return environment;
    }

    @Test
    void theDatabaseGivesTheLocalAddress() {
        var environment = withDatabase(Map.of());

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("reservation.clickhouse.url"))
                .isEqualTo("jdbc:clickhouse:http://localhost:8123");
    }

    @Test
    void passwordsAreKnownOnlyLocallyAndAreTheUserNames() {
        var production = withDatabase(Map.of());
        var dev = withDatabase(Map.of("reservation.clickhouse.reader.user", "analyst"));
        dev.setActiveProfiles("dev");

        postProcessor.postProcessEnvironment(production, new SpringApplication());
        postProcessor.postProcessEnvironment(dev, new SpringApplication());

        assertThat(production.getProperty("reservation.clickhouse.owner.password"))
                .isNull();
        assertThat(production.getProperty("reservation.clickhouse.reader.password"))
                .isNull();
        assertThat(dev.getProperty("reservation.clickhouse.owner.password")).isEqualTo("reporting_owner");
        assertThat(dev.getProperty("reservation.clickhouse.reader.password")).isEqualTo("analyst");
        assertThat(production.getProperty("reservation.clickhouse.ingest.password"))
                .isNull();
        assertThat(dev.getProperty("reservation.clickhouse.ingest.password")).isEqualTo("reporting_ingest");
    }

    /** Servisin kendi ayarı (application.yaml, ortam değişkeni) her zaman üstün gelir. */
    @Test
    void serviceSettingsWin() {
        var environment = withDatabase(Map.of("reservation.clickhouse.url", "jdbc:clickhouse:http://clickhouse:8123"));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("reservation.clickhouse.url"))
                .isEqualTo("jdbc:clickhouse:http://clickhouse:8123");
    }

    @Test
    void withoutADatabaseNothingIsAdded() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment
                        .getPropertySources()
                        .contains(ClickHouseDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
    }
}
