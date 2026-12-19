package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
 * Gateway'in proxy'sinin hataları (ADR-0053): arkadaki servise ulaşılamazsa ya da servis zamanında yanıt vermezse
 * istemci 502 {@code PLT-API-0001} alır, servislerin kendi çağrılarıyla aynı kod. Çeviri {@link TranslatingProxyExchange}
 * 'de; hata işleyicisi Spring'in istemci tiplerini tanımaz, çeviri olmasa 500 dönerdi.
 *
 * <p>booking-service'in adresinde kimse dinlemiyor (kapatılmış bir port). inventory-service yerine JDK'nın HTTP
 * sunucusu: yavaş yol proxy'nin okuma süresinden (testte 1 saniye) uzun bekler, çatışma yolu servisin kendi hata
 * yanıtını verir.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ProxyFailureIT {

    static final Duration READ_TIMEOUT = Duration.ofSeconds(1);

    static final HttpServer BACKEND = startBackend();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("reservation.gateway.proxy.read-timeout", READ_TIMEOUT::toString);
        registry.add(
                "services.inventory-service.url",
                () -> "http://localhost:" + BACKEND.getAddress().getPort());
        registry.add("services.booking-service.url", () -> "http://localhost:" + closedPort());
    }

    @Autowired
    RestTestClient client;

    @AfterAll
    static void stopBackend() {
        BACKEND.stop(0);
    }

    @Test
    void anUnreachableServiceIsABadGateway() {
        String body = badGateway("/api/v1/bookings");

        assertThat(body).doesNotContain("localhost").doesNotContain("Connection refused");
    }

    @Test
    void aServiceThatDoesNotAnswerInTimeIsABadGateway() {
        long start = System.nanoTime();

        badGateway("/api/v1/events/slow");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(READ_TIMEOUT.multipliedBy(3));
    }

    /** Servisin kendi hata yanıtı çeviri değildir: kodu ve durumuyla olduğu gibi iletilir. */
    @Test
    void theServicesOwnErrorIsForwardedAsItIs() {
        client.get()
                .uri("/api/v1/events/conflict")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("INV-BUS-0004");
    }

    private String badGateway(String path) {
        byte[] body = client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-API-0001")
                .returnResult()
                .getResponseBody();
        assertThat(body).isNotNull();
        return new String(body, StandardCharsets.UTF_8);
    }

    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                int status = 200;
                String json = "{\"items\":[],\"next\":null}";
                if (path.endsWith("/slow")) {
                    sleep(READ_TIMEOUT.multipliedBy(2));
                } else if (path.endsWith("/conflict")) {
                    status = 409;
                    json = "{\"status\":409,\"errorCode\":\"INV-BUS-0004\"}";
                }
                byte[] body = json.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/problem+json");
                exchange.sendResponseHeaders(status, body.length);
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
