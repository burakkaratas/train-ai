package com.reservation.platform.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class ServerDefaultsEnvironmentPostProcessorTest {

    private static final String ACCEPT_COUNT = "server.tomcat.accept-count";

    private final ServerDefaultsEnvironmentPostProcessor postProcessor = new ServerDefaultsEnvironmentPostProcessor();

    @Test
    void theConnectionQueueIsLongerThanTomcats() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ACCEPT_COUNT, Integer.class)).isEqualTo(1000);
    }

    /** Kapanış graceful ve faz süresi açık (ADR-0068): chart'ın grace period formülü bu değere dayanır. */
    @Test
    void shutdownIsGracefulWithAnExplicitPhaseTimeout() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(environment.getProperty("spring.lifecycle.timeout-per-shutdown-phase"))
                .isEqualTo("30s");
    }

    /** Proxy başlıkları her ortamda Tomcat'te işlenir (ADR-0077); Spring Boot bunu yalnızca Kubernetes'te seçerdi. */
    @Test
    void forwardedHeadersAreHandledByTheWebServerEverywhere() {
        var environment = new StandardEnvironment();

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("server.request.header.forwarded.strategy"))
                .isEqualTo("web-server");
    }

    @Test
    void anyOtherSourceWins() {
        var environment = new StandardEnvironment();
        // Ör. SERVER_TOMCAT_ACCEPT_COUNT=200 ortam değişkeni.
        environment.getPropertySources().addFirst(new MapPropertySource("env", Map.of(ACCEPT_COUNT, "200")));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty(ACCEPT_COUNT, Integer.class)).isEqualTo(200);
    }
}
