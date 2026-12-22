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

    /** Havuz (ADR-0073): sabit 10, dolunca 2 s bekleme, 25 dakika ömür, dakikada bir yoklama; ortam havuzu değiştirir. */
    @Test
    void poolIsFixedAndWaitsAsLongAsTheCallerReads() {
        var environment = withSchema("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.hikari.maximum-pool-size"))
                .isEqualTo("10");
        assertThat(environment.getProperty("spring.datasource.hikari.minimum-idle"))
                .isEqualTo("10");
        assertThat(environment.getProperty("spring.datasource.hikari.connection-timeout"))
                .isEqualTo("2000");
        assertThat(environment.getProperty("spring.datasource.hikari.max-lifetime"))
                .isEqualTo("1500000");
        assertThat(environment.getProperty("spring.datasource.hikari.keepalive-time"))
                .isEqualTo("60000");
    }

    @Test
    void theEnvironmentChangesThePoolSize() {
        var environment = withSchema("inventory");
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource("env", Map.of("spring.datasource.hikari.maximum-pool-size", "5")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.datasource.hikari.maximum-pool-size"))
                .isEqualTo("5");
    }

    /** Sızıntı tespiti yalnızca dev ve test'te; üretimde her alımda yığın izi toplanmaz. */
    @Test
    void leakDetectionIsOnOnlyOutsideProduction() {
        var production = withSchema("inventory");
        var dev = withSchema("inventory");
        dev.setActiveProfiles("dev");
        var test = withSchema("inventory");
        test.setActiveProfiles("test");

        postProcessor.postProcessEnvironment(production, new SpringApplication());
        postProcessor.postProcessEnvironment(dev, new SpringApplication());
        postProcessor.postProcessEnvironment(test, new SpringApplication());

        assertThat(production.getProperty("spring.datasource.hikari.leak-detection-threshold"))
                .isNull();
        assertThat(dev.getProperty("spring.datasource.hikari.leak-detection-threshold"))
                .isEqualTo("10000");
        assertThat(test.getProperty("spring.datasource.hikari.leak-detection-threshold"))
                .isEqualTo("10000");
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

    /** bootRun: build-logic spring.profiles.default=dev verir; compose'daki parola. */
    @Test
    void devProfileUsesTheComposePassword() {
        var environment = withSchema("booking");
        environment.setDefaultProfiles("dev");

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
