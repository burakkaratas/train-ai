package com.reservation.platform.management;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class ManagementDefaultsEnvironmentPostProcessorTest {

    private final ManagementDefaultsEnvironmentPostProcessor postProcessor =
            new ManagementDefaultsEnvironmentPostProcessor();

    @Test
    void withoutAProfileOnlyHealthAndInfoAreExposed() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ManagementDefaultsEnvironmentPostProcessor.EXPOSURE))
                .isEqualTo("health,info");
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "test"})
    void prodAndTestExposeOnlyHealthAndInfo(String profile) {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles(profile);

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ManagementDefaultsEnvironmentPostProcessor.EXPOSURE))
                .isEqualTo("health,info");
    }

    @Test
    void devExposesTheDevelopmentEndpointsButNoDumps() {
        var environment = new StandardEnvironment();
        environment.setDefaultProfiles("dev");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ManagementDefaultsEnvironmentPostProcessor.EXPOSURE))
                .isEqualTo("health,info,metrics,loggers,env,configprops,quartz,scheduledtasks")
                .doesNotContain("heapdump", "threaddump");
    }

    @Test
    void theServiceOrTheEnvironmentWins() {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles("dev");
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "application", Map.of(ManagementDefaultsEnvironmentPostProcessor.EXPOSURE, "health")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ManagementDefaultsEnvironmentPostProcessor.EXPOSURE))
                .isEqualTo("health");
    }

    /** ADR-0050: probe grupları her ortamda; veritabanı olan serviste readiness onu bekler, liveness beklemez. */
    @Test
    void readinessWaitsForTheDatabaseWhenThereIsOne() {
        var environment = new StandardEnvironment();

        var withDatabase = ManagementDefaultsEnvironmentPostProcessor.defaults(environment, true);
        var withoutDatabase = ManagementDefaultsEnvironmentPostProcessor.defaults(environment, false);

        assertThat(withDatabase)
                .containsEntry(ManagementDefaultsEnvironmentPostProcessor.PROBES, true)
                .containsEntry(ManagementDefaultsEnvironmentPostProcessor.READINESS, "readinessState,db")
                .doesNotContainKey("management.endpoint.health.group.liveness.include");
        assertThat(withoutDatabase)
                .containsEntry(ManagementDefaultsEnvironmentPostProcessor.PROBES, true)
                .doesNotContainKey(ManagementDefaultsEnvironmentPostProcessor.READINESS);
    }
}
