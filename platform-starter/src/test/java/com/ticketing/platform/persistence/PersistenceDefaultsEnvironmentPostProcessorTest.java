package com.ticketing.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.platform.error.PlatformErrorCodes;
import com.ticketing.platform.error.SystemException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class PersistenceDefaultsEnvironmentPostProcessorTest {

    private final PersistenceDefaultsEnvironmentPostProcessor postProcessor =
            new PersistenceDefaultsEnvironmentPostProcessor();

    private static StandardEnvironment withSchema(String schema) {
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "application", Map.of(PersistenceDefaultsEnvironmentPostProcessor.SCHEMA, schema)));
        return environment;
    }

    @Test
    void schemaGivesTheConnectionDefaults() {
        var environment = withSchema("event");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://localhost:5432/ticketing");
        assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("event");
        assertThat(environment.getProperty("spring.datasource.hikari.schema")).isEqualTo("event");
        assertThat(environment.getProperty("spring.datasource.hikari.pool-name"))
                .isEqualTo("event");
    }

    /** Üretimde parola ortamdan gelmeli; varsayılan bir parola yok. */
    @Test
    void noPasswordOutsideTheLocalProfile() {
        var environment = withSchema("event");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.password")).isNull();
    }

    /** bootRun: build-logic spring.profiles.default=local verir; compose'daki parola. */
    @Test
    void localProfileUsesTheComposePassword() {
        var environment = withSchema("booking");
        environment.setDefaultProfiles("local");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("booking");
    }

    /** Ortam değişkeni (SPRING_DATASOURCE_URL) ya da application.yaml her zaman üstün gelir. */
    @Test
    void explicitSettingsWin() {
        var environment = withSchema("event");
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "systemEnvironment",
                        Map.of("spring.datasource.url", "jdbc:postgresql://db.prod:5432/tickets")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://db.prod:5432/tickets");
        assertThat(environment.getPropertySources().stream().reduce((first, second) -> second))
                .get()
                .extracting(source -> source.getName())
                .isEqualTo(PersistenceDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME);
    }

    /** Veritabanı olmayan proje (gateway): hiçbir şey eklenmez, Spring Boot DataSource aramaz. */
    @Test
    void withoutSchemaNothingIsAdded() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment
                        .getPropertySources()
                        .contains(PersistenceDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
        assertThat(environment.getProperty("spring.datasource.url")).isNull();
    }

    /** Şema adı rol adı ve SQL tanımlayıcısıdır; tırnak gerektiren ad uygulamayı açmaz. */
    @Test
    void invalidSchemaNameStopsTheApplication() {
        var environment = withSchema("Event-Service");

        assertThatThrownBy(() -> postProcessor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOfSatisfying(
                        SystemException.class,
                        exception -> assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID));
    }
}
