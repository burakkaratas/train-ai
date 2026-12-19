package com.reservation.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class SecurityDefaultsEnvironmentPostProcessorTest {

    private static final String ISSUER = "spring.security.oauth2.resourceserver.jwt.issuer-uri";
    private static final String JWK_SET_URI = "spring.security.oauth2.resourceserver.jwt.jwk-set-uri";

    private final SecurityDefaultsEnvironmentPostProcessor postProcessor =
            new SecurityDefaultsEnvironmentPostProcessor();

    @Test
    void providesDefaultsWhenServiceSetsNothing() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ISSUER)).isEqualTo("http://localhost:8180/realms/reservation");
        assertThat(environment.getProperty("spring.security.oauth2.resourceserver.jwt.audiences"))
                .isEqualTo("reservation-api");
    }

    @Test
    void serviceConfigurationAlwaysWins() {
        var environment = new StandardEnvironment();
        // application.yaml veya ortam değişkeni gibi herhangi bir kaynak.
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource("service", Map.of(ISSUER, "http://keycloak:8080/realms/reservation")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ISSUER)).isEqualTo("http://keycloak:8080/realms/reservation");
        assertThat(environment.getPropertySources().stream().reduce((first, second) -> second))
                .get()
                .extracting(source -> source.getName())
                .isEqualTo(SecurityDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME);
    }

    /** İç adres verilmezse anahtarlar issuer'dan alınır: tek adresli ortamda (bootRun, testler) davranış aynı. */
    @Test
    void keysComeFromTheIssuerWithoutAnInternalAddress() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(JWK_SET_URI))
                .isEqualTo("http://localhost:8180/realms/reservation/protocol/openid-connect/certs");
    }

    /** ADR-0050: issuer dışarıdaki adres kalır, anahtarlar ağın içinden alınır (compose, Kubernetes). */
    @Test
    void keysComeFromTheInternalAddressWhenItIsGiven() {
        var environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "environment",
                        Map.of(
                                SecurityDefaultsEnvironmentPostProcessor.INTERNAL_URI,
                                "http://keycloak:8080/realms/reservation")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ISSUER)).isEqualTo("http://localhost:8180/realms/reservation");
        assertThat(environment.getProperty(JWK_SET_URI))
                .isEqualTo("http://keycloak:8080/realms/reservation/protocol/openid-connect/certs");
    }
}
