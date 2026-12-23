package com.reservation.platform.aot;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** Eğitim koşusu altyapıya bağlanmaz (ADR-0067); başka profilde hiçbir şey değişmez. */
class TrainingDefaultsEnvironmentPostProcessorTest {

    private final TrainingDefaultsEnvironmentPostProcessor postProcessor =
            new TrainingDefaultsEnvironmentPostProcessor();

    private static StandardEnvironment with(Map<String, Object> properties, String... profiles) {
        var environment = new StandardEnvironment();
        environment.setActiveProfiles(profiles);
        environment.getPropertySources().addFirst(new MapPropertySource("application", properties));
        return environment;
    }

    @Test
    void trainingIsAKnownProfile() {
        assertThat(ReservationProfiles.KNOWN).contains(ReservationProfiles.TRAINING);
        assertThat(ReservationProfiles.isTraining(with(Map.of(), "training"))).isTrue();
        assertThat(ReservationProfiles.isTraining(with(Map.of()))).isFalse();
    }

    @Test
    void inTrainingNothingConnectsToTheInfrastructure() {
        var environment = with(Map.of(), "training");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.flyway.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("reservation.clickhouse.migrations.enabled"))
                .isEqualTo("false");
        assertThat(environment.getProperty("spring.datasource.hikari.initialization-fail-timeout"))
                .isEqualTo("-1");
        assertThat(environment.getProperty("spring.jpa.database")).isEqualTo("postgresql");
        assertThat(environment.getProperty("spring.jpa.database-platform")).isNull();
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("none");
        assertThat(environment.getProperty("spring.jpa.properties.hibernate.boot.allow_jdbc_metadata_access"))
                .isEqualTo("false");
        assertThat(environment.getProperty("spring.quartz.job-store-type")).isEqualTo("memory");
        assertThat(environment.getProperty("spring.quartz.auto-startup")).isEqualTo("false");
        assertThat(environment.getProperty("reservation.warmup.enabled")).isEqualTo("false");
    }

    /** Eğitimde servisin kendi ayarı ya da ortam değişkeni bağlantı açtıramaz: kaynak en üstte. */
    @Test
    void trainingOverridesTheServiceAndTheEnvironment() {
        var environment =
                with(Map.of("spring.flyway.enabled", "true", "spring.quartz.job-store-type", "jdbc"), "training");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.flyway.enabled")).isEqualTo("false");
        assertThat(environment.getProperty("spring.quartz.job-store-type")).isEqualTo("memory");
        assertThat(environment.getPropertySources().iterator().next().getName())
                .isEqualTo(TrainingDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME);
    }

    @Test
    void outsideTrainingNothingIsAdded() {
        for (String profile : new String[] {"dev", "test", "prod"}) {
            var environment = with(Map.of(), profile);

            postProcessor.postProcessEnvironment(environment, new SpringApplication());

            assertThat(environment
                            .getPropertySources()
                            .contains(TrainingDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                    .as(profile)
                    .isFalse();
            assertThat(environment.getProperty("spring.flyway.enabled"))
                    .as(profile)
                    .isNull();
        }
    }
}
