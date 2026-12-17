package com.reservation.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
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
        var environment = withSchema("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.url"))
                .isEqualTo("jdbc:postgresql://localhost:5432/reservation");
        assertThat(environment.getProperty("spring.datasource.username")).isEqualTo("inventory");
        assertThat(environment.getProperty("spring.datasource.hikari.schema")).isEqualTo("inventory");
        assertThat(environment.getProperty("spring.datasource.hikari.pool-name"))
                .isEqualTo("inventory");
    }

    /** Flyway şemanın sahibiyle bağlanır (ADR-0023); uygulama yalnızca veri rolüyle. */
    @Test
    void flywayConnectsAsTheSchemaOwner() {
        var environment = withSchema("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.flyway.user")).isEqualTo("inventory_owner");
        assertThat(environment.getProperty("spring.flyway.default-schema")).isEqualTo("inventory");
        assertThat(environment.getProperty("spring.flyway.create-schemas")).isEqualTo("false");
        assertThat(environment.getProperty("spring.flyway.locations"))
                .isEqualTo("classpath:db/migration,classpath:com/reservation/platform/persistence/flyway");
        assertThat(environment.getProperty("spring.flyway.validate-migration-naming"))
                .isEqualTo("true");
        assertThat(environment.getProperty("spring.flyway.placeholders[application_role]"))
                .isEqualTo("inventory");
    }

    /** Şemayı Flyway yönetir; Hibernate yalnızca denetler, bağlantıyı istek boyunca tutmaz (ADR-0024). */
    @Test
    void hibernateOnlyValidatesTheSchema() {
        var environment = withSchema("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(environment.getProperty("spring.jpa.open-in-view")).isEqualTo("false");
    }

    /** Sayfalama ile koleksiyon fetch join'i bellekte sayfalanmaz, hata verir (ADR-0025). */
    @Test
    void paginationIsNeverAppliedInMemory() {
        var environment = withSchema("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(
                        "spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch"))
                .isEqualTo("true");
    }

    /** Satır kilidi sonsuza kadar beklenmez (ADR-0028). */
    @Test
    void rowLocksAreNotAwaitedForever() {
        var environment = withSchema("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.jpa.properties.jakarta.persistence.lock.timeout"))
                .isEqualTo("5000");
    }

    /** Üretimde parolalar ortamdan gelmeli; varsayılan bir parola yok. */
    @Test
    void noPasswordOutsideTheLocalProfile() {
        var environment = withSchema("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.password")).isNull();
        assertThat(environment.getProperty("spring.flyway.password")).isNull();
    }

    /** bootRun: build-logic spring.profiles.default=local verir; compose'daki parola. */
    @Test
    void localProfileUsesTheComposePassword() {
        var environment = withSchema("booking");
        environment.setDefaultProfiles("local");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("booking");
        assertThat(environment.getProperty("spring.flyway.password")).isEqualTo("booking_owner");
    }

    /** Ortam değişkeni (SPRING_DATASOURCE_URL) ya da application.yaml her zaman üstün gelir. */
    @Test
    void explicitSettingsWin() {
        var environment = withSchema("inventory");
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
        var environment = withSchema("Inventory-Service");

        assertThatThrownBy(() -> postProcessor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOfSatisfying(
                        SystemException.class,
                        exception -> assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID));
    }

    /** PostgreSQL adları en çok 63 bayt; "_owner" eki sığmalı. 57 karakter geçer, 58 geçmez. */
    @Test
    void schemaLeavesRoomForTheOwnerSuffix() {
        String longest = "a".repeat(57);
        var accepted = withSchema(longest);
        postProcessor.postProcessEnvironment(accepted, new SpringApplication());
        assertThat(accepted.getProperty("spring.flyway.user")).hasSize(63);

        assertThatThrownBy(
                        () -> postProcessor.postProcessEnvironment(withSchema("a".repeat(58)), new SpringApplication()))
                .isInstanceOf(SystemException.class);
    }
}
