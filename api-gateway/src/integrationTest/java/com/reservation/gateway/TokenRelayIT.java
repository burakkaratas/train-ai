package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Token relay (ADR-0013): gateway token'ı doğrular ve arkadaki servise aynen iletir.
 *
 * <p>Arkadaki inventory-service yerine JDK'nın yerleşik HTTP sunucusu çalışır ve gelen {@code Authorization} başlığını
 * kaydeder. Böylece iki şey ayrı ayrı görülür: gateway geçersiz isteği servise hiç göndermiyor mu, geçerli isteğin
 * token'ı servise ulaşıyor mu?
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class TokenRelayIT {

    /** Sahte servisin gördüğü Authorization başlıkları (başlık yoksa boş metin). */
    static final List<String> RECEIVED = new CopyOnWriteArrayList<>();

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

    @BeforeEach
    void clear() {
        RECEIVED.clear();
    }

    @AfterAll
    static void stopBackend() {
        BACKEND.stop(0);
    }

    @Test
    void validTokenIsForwardedToTheService() {
        String token = ReservationKeycloak.accessToken("ayse");

        client.get()
                .uri("/api/v1/events")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();

        assertThat(RECEIVED).containsExactly("Bearer " + token);
    }

    @Test
    void requestWithoutTokenNeverReachesTheService() {
        client.get().uri("/api/v1/events").exchange().expectStatus().isUnauthorized();

        assertThat(RECEIVED).isEmpty();
    }

    @Test
    void forgedTokenNeverReachesTheService() {
        client.get()
                .uri("/api/v1/events")
                .headers(headers -> headers.setBearerAuth("eyJhbGciOiJub25lIn0.eyJzdWIiOiJhZGEifQ."))
                .exchange()
                .expectStatus()
                .isUnauthorized();

        assertThat(RECEIVED).isEmpty();
    }

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                @Nullable String authorization = exchange.getRequestHeaders().getFirst("Authorization");
                RECEIVED.add(authorization == null ? "" : authorization);
                byte[] body = "{\"items\":[],\"next\":null}".getBytes(StandardCharsets.UTF_8);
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
