package com.reservation.platform.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class RedisDefaultsEnvironmentPostProcessorTest {

    private final RedisDefaultsEnvironmentPostProcessor postProcessor = new RedisDefaultsEnvironmentPostProcessor();

    private static StandardEnvironment withNamespace(String namespace) {
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "application", Map.of(RedisDefaultsEnvironmentPostProcessor.NAMESPACE, namespace)));
        return environment;
    }

    @Test
    void namespaceGivesTheConnectionDefaults() {
        var environment = withNamespace("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.data.redis.host")).isEqualTo("localhost");
        assertThat(environment.getProperty("spring.data.redis.port")).isEqualTo("6379");
        assertThat(environment.getProperty("spring.data.redis.username")).isEqualTo("inventory");
        assertThat(environment.getProperty("spring.data.redis.client-name")).isEqualTo("inventory");
    }

    /** Redis takılırsa istek bir dakika (Lettuce'un varsayılanı) beklemez. */
    @Test
    void aStuckRedisFailsFast() {
        var environment = withNamespace("inventory");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.data.redis.connect-timeout")).isEqualTo("2s");
        assertThat(environment.getProperty("spring.data.redis.timeout")).isEqualTo("1s");
    }

    @Test
    void passwordIsKnownOnlyLocally() {
        var production = withNamespace("inventory");
        var local = withNamespace("inventory");
        local.setActiveProfiles("local");

        postProcessor.postProcessEnvironment(production, new SpringApplication());
        postProcessor.postProcessEnvironment(local, new SpringApplication());

        assertThat(production.getProperty("spring.data.redis.password")).isNull();
        assertThat(local.getProperty("spring.data.redis.password")).isEqualTo("inventory");
    }

    /** Servisin kendi ayarı (application.yaml, ortam değişkeni) her zaman üstün gelir. */
    @Test
    void serviceSettingsWin() {
        var environment = withNamespace("inventory");
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource("env", Map.of("spring.data.redis.host", "redis.internal")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.data.redis.host")).isEqualTo("redis.internal");
    }

    @Test
    void withoutNamespaceNothingIsAdded() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment
                        .getPropertySources()
                        .contains(RedisDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME))
                .isFalse();
    }

    /** Önek ACL'in anahtar kalıbına girer: joker ya da ayırıcı olamaz. */
    @ParameterizedTest(name = "namespace: [{0}]")
    @ValueSource(strings = {"Event", "inventory:*", "event*", "inventory-service", "1event", ""})
    void invalidNamespaceStopsTheApplication(String namespace) {
        var environment = withNamespace(namespace);

        assertThatThrownBy(() -> postProcessor.postProcessEnvironment(environment, new SpringApplication()))
                .isInstanceOfSatisfying(
                        SystemException.class,
                        exception -> assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID));
    }
}
