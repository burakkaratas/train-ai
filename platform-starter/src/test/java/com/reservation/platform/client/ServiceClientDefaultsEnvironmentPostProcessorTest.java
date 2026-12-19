package com.reservation.platform.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class ServiceClientDefaultsEnvironmentPostProcessorTest {

    private static final String ISSUER = "spring.security.oauth2.resourceserver.jwt.issuer-uri";
    private static final String TOKEN_URI = "spring.security.oauth2.client.provider.reservation.token-uri";

    private final ServiceClientDefaultsEnvironmentPostProcessor postProcessor =
            new ServiceClientDefaultsEnvironmentPostProcessor();

    /** ADR-0045: yerelde Keycloak'taki gizli anahtar istemcinin adı (compose'daki parolalar gibi). */
    @Test
    void devUsesTheClientNameAsTheSecret() {
        var environment = named("booking-service");
        environment.setDefaultProfiles("dev");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ServiceClientDefaultsEnvironmentPostProcessor.CLIENT_SECRET))
                .isEqualTo("booking-service");
    }

    /** Öbür ortamlarda gizli anahtar ortamdan gelir; bilinen bir değerle çalışmaktansa token alınamaz. */
    @ParameterizedTest
    @ValueSource(strings = {"prod", "test"})
    void otherEnvironmentsHaveNoSecret(String profile) {
        var environment = named("booking-service");
        environment.setActiveProfiles(profile);

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ServiceClientDefaultsEnvironmentPostProcessor.CLIENT_SECRET))
                .isNull();
        assertThat(environment.getProperty("spring.security.oauth2.client.registration.reservation-service.client-id"))
                .isEqualTo("booking-service");
    }

    @Test
    void withoutAProfileThereIsNoSecret() {
        var environment = named("payment-service");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ServiceClientDefaultsEnvironmentPostProcessor.CLIENT_SECRET))
                .isNull();
    }

    /** ADR-0050: servis token'ı realm'in ağdaki adresinden; verilmezse issuer'dan. */
    @Test
    void theTokenComesFromTheInternalAddressOrTheIssuer() {
        var withoutInternal = named("booking-service");
        withoutInternal
                .getPropertySources()
                .addLast(new MapPropertySource("issuer", Map.of(ISSUER, "http://localhost:8180/realms/reservation")));
        var withInternal = named("booking-service");
        withInternal
                .getPropertySources()
                .addLast(new MapPropertySource(
                        "issuer",
                        Map.of(
                                ISSUER,
                                "http://localhost:8180/realms/reservation",
                                "reservation.keycloak.internal-uri",
                                "http://keycloak:8080/realms/reservation")));

        postProcessor.postProcessEnvironment(withoutInternal, new SpringApplication());
        postProcessor.postProcessEnvironment(withInternal, new SpringApplication());

        assertThat(withoutInternal.getProperty(TOKEN_URI))
                .isEqualTo("http://localhost:8180/realms/reservation/protocol/openid-connect/token");
        assertThat(withInternal.getProperty(TOKEN_URI))
                .isEqualTo("http://keycloak:8080/realms/reservation/protocol/openid-connect/token");
    }

    private static StandardEnvironment named(String name) {
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource("application", Map.of("spring.application.name", name)));
        return environment;
    }
}
