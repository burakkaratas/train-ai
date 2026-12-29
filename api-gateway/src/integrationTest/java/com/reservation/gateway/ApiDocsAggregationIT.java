package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Gateway'deki toplu Swagger UI (ADR-0015): servislerin belgeleri gateway üzerinden okunur.
 *
 * <p>inventory-service yerine JDK'nın HTTP sunucusu bir belge döner ve hangi yolun istendiğini kaydeder. Keycloak
 * gerekmez: belge yolları token istemez.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        // Belge yalnızca dev ve test profilinde açık (ADR-0045); testler profil kullanmaz, belgeyi açıkça açar.
        properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureRestTestClient
class ApiDocsAggregationIT {

    static final String SERVICE_DOCS = "{\"openapi\":\"3.1.0\",\"servers\":[{\"url\":\"/\"}]}";

    static final List<String> REQUESTED_PATHS = new CopyOnWriteArrayList<>();

    static final HttpServer BACKEND = startBackend();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add(
                "services.inventory-service.url",
                () -> "http://localhost:" + BACKEND.getAddress().getPort());
    }

    @Autowired
    RestTestClient client;

    @AfterAll
    static void stopBackend() {
        BACKEND.stop(0);
    }

    @Test
    void serviceDocsAreServedThroughTheGatewayWithoutToken() {
        client.get()
                .uri("/v3/api-docs/inventory-service")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .isEqualTo(SERVICE_DOCS);

        // Gateway yolu servisin kendi belge yoluna çevirir (SetPath).
        assertThat(REQUESTED_PATHS).containsExactly("/v3/api-docs");
    }

    @Test
    void swaggerUiListsTheServices() {
        client.get()
                .uri("/v3/api-docs/swagger-config")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                // springdoc listeyi ada göre sıralar: sıra değil, ad ve adres denetlenir.
                .jsonPath("$.urls[?(@.name == 'inventory-service')].url")
                .isEqualTo(List.of("/v3/api-docs/inventory-service"))
                .jsonPath("$.urls[?(@.name == 'booking-service')].url")
                .isEqualTo(List.of("/v3/api-docs/booking-service"))
                .jsonPath("$.urls[?(@.name == 'membership-service')].url")
                .isEqualTo(List.of("/v3/api-docs/membership-service"))
                .jsonPath("$.urls[?(@.name == 'reporting-service')].url")
                .isEqualTo(List.of("/v3/api-docs/reporting-service"))
                .jsonPath("$['urls.primaryName']")
                .isEqualTo("inventory-service");
    }

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                REQUESTED_PATHS.add(exchange.getRequestURI().getPath());
                byte[] body = SERVICE_DOCS.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
