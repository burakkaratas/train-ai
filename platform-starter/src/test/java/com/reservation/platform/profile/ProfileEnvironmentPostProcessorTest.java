package com.reservation.platform.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;

class ProfileEnvironmentPostProcessorTest {

    private final ProfileEnvironmentPostProcessor postProcessor = new ProfileEnvironmentPostProcessor();

    @TempDir
    Path secrets;

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "prod"})
    void knownProfilesStart(String profile) {
        var environment = withoutSecrets();
        environment.setActiveProfiles(profile);

        assertThatNoException().isThrownBy(() -> postProcess(environment));
    }

    /** Profil verilmezse Spring "default" profilini kullanır: profilsiz çalışma, prod kadar sıkı. */
    @Test
    void noProfileStarts() {
        assertThatNoException().isThrownBy(() -> postProcess(withoutSecrets()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"prd", "production", "local", "default"})
    void anUnknownActiveProfileStopsTheService(String profile) {
        var environment = withoutSecrets();
        environment.setActiveProfiles("dev", profile);

        assertThatThrownBy(() -> postProcess(environment)).isInstanceOfSatisfying(SystemException.class, exception -> {
            assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CONFIGURATION_INVALID);
            assertThat(exception.args()).containsExactly("spring.profiles.active", profile);
        });
    }

    /** bootRun'un varsayılanı da denetlenir: eski bir build-logic "local" verirse servis açılmaz. */
    @Test
    void anUnknownDefaultProfileStopsTheService() {
        var environment = withoutSecrets();
        environment.setDefaultProfiles("local");

        assertThatThrownBy(() -> postProcess(environment))
                .isInstanceOfSatisfying(
                        SystemException.class,
                        exception -> assertThat(exception.args()).containsExactly("spring.profiles.default", "local"));
    }

    @Test
    void secretsAreReadFromMountedFiles() throws IOException {
        Files.writeString(secrets.resolve("spring.datasource.password"), "s3cret\n");
        var environment = new StandardEnvironment();
        environment.getPropertySources().addLast(new MapPropertySource("application", Map.of("a", "b")));
        environment.getPropertySources().addFirst(new MapPropertySource("secretsDirectory", directory()));

        postProcess(environment);

        assertThat(environment.getProperty("spring.datasource.password")).isEqualTo("s3cret");
        assertThat(environment.getPropertySources().stream().map(PropertySource::getName))
                .as("ortam değişkeninden sonra, application.yaml'dan önce")
                .containsSubsequence(
                        StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        ProfileEnvironmentPostProcessor.SECRETS_SOURCE_NAME,
                        "application");
    }

    @Test
    void withoutTheSystemEnvironmentSecretsComeLast() throws IOException {
        Files.writeString(secrets.resolve("spring.data.redis.password"), "r3dis");
        var environment = new MockEnvironment()
                .withProperty(ProfileEnvironmentPostProcessor.SECRETS_DIRECTORY, secrets.toString());

        postProcess(environment);

        assertThat(environment.getProperty("spring.data.redis.password")).isEqualTo("r3dis");
        assertThat(environment.getPropertySources().stream().reduce((first, second) -> second))
                .get()
                .extracting(PropertySource::getName)
                .isEqualTo(ProfileEnvironmentPostProcessor.SECRETS_SOURCE_NAME);
    }

    @Test
    void withoutTheDirectoryNothingIsAdded() {
        var environment = withoutSecrets();

        postProcess(environment);

        assertThat(environment.getPropertySources().contains(ProfileEnvironmentPostProcessor.SECRETS_SOURCE_NAME))
                .isFalse();
    }

    private StandardEnvironment withoutSecrets() {
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "secretsDirectory",
                        Map.of(
                                ProfileEnvironmentPostProcessor.SECRETS_DIRECTORY,
                                secrets.resolve("none").toString())));
        return environment;
    }

    private Map<String, Object> directory() {
        return Map.of(ProfileEnvironmentPostProcessor.SECRETS_DIRECTORY, secrets.toString());
    }

    private void postProcess(ConfigurableEnvironment environment) {
        postProcessor.postProcessEnvironment(environment, new SpringApplication());
    }
}
