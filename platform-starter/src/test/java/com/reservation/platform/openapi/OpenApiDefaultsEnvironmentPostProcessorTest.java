package com.reservation.platform.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class OpenApiDefaultsEnvironmentPostProcessorTest {

    private static final String PKCE = "springdoc.swagger-ui.oauth.use-pkce-with-authorization-code-grant";

    private final OpenApiDefaultsEnvironmentPostProcessor postProcessor = new OpenApiDefaultsEnvironmentPostProcessor();

    @Test
    void swaggerUiUsesPublicClientWithPkce() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("springdoc.swagger-ui.oauth.client-id"))
                .isEqualTo("reservation-web");
        assertThat(environment.getProperty(PKCE, Boolean.class)).isTrue();
        assertThat(environment.getProperty("springdoc.swagger-ui.oauth.client-secret"))
                .isNull();
        assertThat(environment.getProperty("springdoc.writer-with-order-by-keys", Boolean.class))
                .isTrue();
    }

    @Test
    void docsStayEnabledUnlessTheEnvironmentTurnsThemOff() {
        var environment = new StandardEnvironment();
        // Üretim: SPRINGDOC_API_DOCS_ENABLED=false gibi herhangi bir kaynak.
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource("production", Map.of("springdoc.api-docs.enabled", "false")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("springdoc.api-docs.enabled", Boolean.class))
                .isFalse();
        assertThat(environment.getPropertySources().stream().reduce((first, second) -> second))
                .get()
                .extracting(source -> source.getName())
                .isEqualTo(OpenApiDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME);
    }
}
