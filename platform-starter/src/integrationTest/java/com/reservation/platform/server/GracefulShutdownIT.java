package com.reservation.platform.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.security.TestApplication;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Kapanış graceful (ADR-0068): context kapanırken eldeki istek bitirilir ve yanıtı alınır, readiness
 * {@code REFUSING_TRAFFIC} olur, sonra port kapanır. Kubernetes'in SIGTERM'i burada {@code close()}; pod'daki sıra: silme →
 * Endpoints'ten çıkış → preStop → SIGTERM → bu test → SIGKILL (grace period dolarsa).
 *
 * <p>Uzun istek: {@code /actuator/health/slow} grubu (herkese açık yol), göstergesi ({@code slowProbe}; grup adıyla aynı
 * olamaz) bir buçuk saniye uyur. Uygulamanın
 * bir uç noktası yerine sağlık grubu: güvenlik yapılandırması değişmeden, token'sız.
 */
class GracefulShutdownIT {

    static final Duration SLOW = Duration.ofMillis(1_500);

    @Configuration(proxyBeanMethods = false)
    static class SlowHealth {
        @Bean
        HealthIndicator slowProbe() {
            return () -> {
                try {
                    Thread.sleep(SLOW);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return Health.down().withDetail("interrupted", true).build();
                }
                return Health.up().build();
            };
        }
    }

    @Test
    void anInFlightRequestFinishesAndReadinessDropsBeforeThePortCloses() throws Exception {
        List<ReadinessState> readiness = new CopyOnWriteArrayList<>();
        var application = new SpringApplication(TestApplication.class, SlowHealth.class);
        application.addListeners((ApplicationListener<AvailabilityChangeEvent<?>>) event -> {
            if (event.getState() instanceof ReadinessState state) {
                readiness.add(state);
            }
        });
        ConfigurableApplicationContext context = application.run(
                "--server.port=0",
                "--spring.application.name=inventory-service",
                // Keycloak yok: kimsenin dinlemediği port, ısınma token'sız geçer (ADR-0051).
                "--spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:1/realms/reservation",
                "--spring.security.oauth2.client.registration.reservation-service.client-secret=inventory-service",
                "--management.endpoint.health.group.slow.include=slowProbe");
        int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
        var client =
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        assertThat(get(client, port, "/actuator/health/readiness").statusCode()).isEqualTo(200);
        assertThat(readiness).containsExactly(ReadinessState.ACCEPTING_TRAFFIC);

        // Uzun istek yoldayken kapanış başlar.
        CompletableFuture<HttpResponse<String>> inFlight =
                CompletableFuture.supplyAsync(() -> get(client, port, "/actuator/health/slow"));
        Thread.sleep(300);
        long started = System.nanoTime();
        context.close();
        Duration closing = Duration.ofNanos(System.nanoTime() - started);

        // Eldeki istek kesilmedi: yanıt 200 ve kapanış en az isteğin kalan süresi kadar bekledi.
        HttpResponse<String> response = inFlight.join();
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
        assertThat(closing).isGreaterThan(SLOW.minus(Duration.ofMillis(400)));
        // Readiness kapanışta düştü (Spring Boot context kapanırken REFUSING_TRAFFIC yayınlar).
        assertThat(readiness).containsExactly(ReadinessState.ACCEPTING_TRAFFIC, ReadinessState.REFUSING_TRAFFIC);
        // Kapı kapandı.
        assertThatThrownBy(() -> get(client, port, "/actuator/health/readiness"))
                .hasCauseInstanceOf(IOException.class);
    }

    private static HttpResponse<String> get(HttpClient client, int port, String path) {
        try {
            return client.send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                            .timeout(Duration.ofSeconds(10))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
