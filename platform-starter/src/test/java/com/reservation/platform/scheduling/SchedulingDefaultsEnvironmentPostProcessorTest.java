package com.reservation.platform.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** Quartz cluster'ı veritabanı olan serviste kendiliğinden (ADR-0044); gateway'de hiçbir şey. */
class SchedulingDefaultsEnvironmentPostProcessorTest {

    private static final String QUARTZ = "spring.quartz.properties.org.quartz.";

    private final SchedulingDefaultsEnvironmentPostProcessor postProcessor =
            new SchedulingDefaultsEnvironmentPostProcessor();

    private static StandardEnvironment with(Map<String, Object> properties) {
        var environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("application", properties));
        return environment;
    }

    @Test
    void aServiceWithASchemaGetsAClusteredJdbcScheduler() {
        var environment = with(Map.of("reservation.persistence.schema", "booking"));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.quartz.job-store-type")).isEqualTo("jdbc");
        assertThat(environment.getProperty("spring.quartz.jdbc.initialize-schema"))
                .isEqualTo("never");
        assertThat(environment.getProperty("spring.quartz.scheduler-name")).isEqualTo("booking");
        assertThat(environment.getProperty(QUARTZ + "scheduler.instanceId")).isEqualTo("AUTO");
        assertThat(environment.getProperty(QUARTZ + "jobStore.isClustered")).isEqualTo("true");
        assertThat(environment.getProperty(QUARTZ + "jobStore.clusterCheckinInterval"))
                .isEqualTo("7500");
        assertThat(environment.getProperty(QUARTZ + "jobStore.acquireTriggersWithinLock"))
                .isEqualTo("true");
        assertThat(environment.getProperty(QUARTZ + "jobStore.driverDelegateClass"))
                .isEqualTo("org.quartz.impl.jdbcjobstore.PostgreSQLDelegate");
        assertThat(environment.getProperty(QUARTZ + "jobStore.misfireThreshold"))
                .isEqualTo("60000");
        assertThat(environment.getProperty(QUARTZ + "threadPool.threadCount")).isEqualTo("4");
    }

    /** Kapanışta çalışan iş bitirilir; açılışta servisin işleri tablodakilerin üstüne yazılır. */
    @Test
    void jobsFinishOnShutdownAndDefinitionsAreUpdatedOnStartup() {
        var environment = with(Map.of("reservation.persistence.schema", "booking"));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.quartz.wait-for-jobs-to-complete-on-shutdown"))
                .isEqualTo("true");
        assertThat(environment.getProperty("spring.quartz.overwrite-existing-jobs"))
                .isEqualTo("true");
    }

    @Test
    void theServiceOverridesADefault() {
        var environment =
                with(Map.of("reservation.persistence.schema", "booking", QUARTZ + "threadPool.threadCount", "8"));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(QUARTZ + "threadPool.threadCount")).isEqualTo("8");
    }

    /** AOT cache eğitim koşusunda (ADR-0067) veritabanı yok: JDBC JobStore ayarları eklenmez, Quartz bellekte kalır. */
    @Test
    void inTrainingNothingIsAdded() {
        var environment = with(Map.of("reservation.persistence.schema", "booking"));
        environment.setActiveProfiles("training");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment
                        .getPropertySources()
                        .contains(SchedulingDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
        assertThat(environment.getProperty(QUARTZ + "jobStore.isClustered")).isNull();
    }

    /** Gateway'in veritabanı yok: Quartz'ı da yok, ayar da eklenmez. */
    @Test
    void withoutASchemaNothingIsAdded() {
        var environment = with(Map.of());

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment
                        .getPropertySources()
                        .contains(SchedulingDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
        assertThat(environment.getProperty("spring.quartz.job-store-type")).isNull();
    }
}
