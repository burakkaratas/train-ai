package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.logging.AccessLogFilter;
import com.reservation.platform.test.LogLines;
import com.reservation.platform.test.ReservationKeycloak;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

/**
 * Gateway istek başına bir erişim satırı yazar (ADR-0060): sınırdaki tek "canonical log line". Rota eşleşince
 * {@code http.route} rotanın yol deseni; arkadaki servis JDK'nın HTTP sunucusu.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ExtendWith(OutputCaptureExtension.class)
class AccessLogIT {

    static final HttpServer BACKEND = startBackend();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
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
    void aProxiedRequestIsOneAccessLineWithTheRoute(CapturedOutput output) {
        String token = ReservationKeycloak.accessToken("ayse");

        client.get()
                .uri("/api/v1/events/42?page=1")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();

        List<JsonNode> lines = LogLines.awaitFrom(output, AccessLogFilter.class);
        assertThat(lines).as("istek başına tek erişim satırı").hasSize(1);
        JsonNode line = lines.getFirst();
        assertThat(line.get("tags").toString()).isEqualTo("[\"access\"]");
        assertThat(LogLines.text(line, "http.request.method")).isEqualTo("GET");
        assertThat(LogLines.text(line, "http.response.status_code")).isEqualTo("200");
        assertThat(LogLines.text(line, "url.path")).isEqualTo("/api/v1/events/42");
        assertThat(LogLines.text(line, "http.route")).isEqualTo("/api/v1/events/**");
        assertThat(LogLines.text(line, "user.id"))
                .isEqualTo(ReservationKeycloak.subject(token).toString());
        assertThat(LogLines.text(line, "trace.id")).isNotBlank();
        assertThat(line.toString()).doesNotContain("page=1").doesNotContain(token);
    }

    /** Token'sız istek de bir satır: güvenlik zincirinin kodu, kullanıcı yok. */
    @Test
    void aRejectedRequestIsAnAccessLineWithTheCode(CapturedOutput output) {
        client.get().uri("/api/v1/events").exchange().expectStatus().isUnauthorized();

        List<JsonNode> lines = LogLines.awaitFrom(output, AccessLogFilter.class);
        assertThat(lines).hasSize(1);
        assertThat(LogLines.text(lines.getFirst(), "http.response.status_code")).isEqualTo("401");
        assertThat(LogLines.text(lines.getFirst(), "errorCode")).isEqualTo("PLT-SEC-0001");
        assertThat(LogLines.text(lines.getFirst(), "user.id")).isNull();
    }

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
