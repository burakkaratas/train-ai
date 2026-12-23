package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Gateway'in proxy'sinde servis başına devre kesici (ADR-0077): servisin 5xx'i ve ulaşılamaması düşüştür; son 10 isteğin
 * yarısı düşünce (en az 5 istekten sonra) devre açılır, istek servise gitmeden 503 {@code PLT-API-0004} ve
 * {@code Retry-After} alır. 4xx düşüş değildir. Bekleme süresi testte 1 saniye.
 *
 * <p>inventory-service yerine kaydeden bir sunucu, booking-service'in adresinde kimse dinlemiyor.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "reservation.client.circuit-breaker.wait-duration-in-open-state=1s")
@AutoConfigureRestTestClient
class ProxyCircuitBreakerIT {

    static final RecordingBackend BACKEND = RecordingBackend.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("services.inventory-service.url", BACKEND::url);
        registry.add("services.booking-service.url", () -> "http://localhost:" + closedPort());
    }

    @Autowired
    RestTestClient client;

    @Autowired
    ProxyCircuitBreakers circuits;

    @BeforeEach
    void reset() {
        circuits.circuit("inventory-service").reset();
        circuits.circuit("booking-service").reset();
        BACKEND.clear();
    }

    @AfterAll
    static void stopBackend() {
        BACKEND.stop();
    }

    /** Servisin 500'ü olduğu gibi iletilir; beşincisinden sonra devre açık, istek servise gitmez. */
    @Test
    void serverErrorsOpenTheServicesCircuit() {
        for (int i = 0; i < 5; i++) {
            get("/api/v1/events/fail").expectStatus().isEqualTo(500);
        }

        unavailable("/api/v1/events/fail");
        unavailable("/api/v1/events");
        assertThat(BACKEND.count("/api/v1/events/fail")).isEqualTo(5);
        assertThat(BACKEND.count("/api/v1/events")).isZero();
    }

    /** 4xx servisin kararıdır: devre kapalı kalır. */
    @Test
    void clientErrorsKeepTheCircuitClosed() {
        for (int i = 0; i < 10; i++) {
            get("/api/v1/events/conflict").expectStatus().isEqualTo(409);
        }

        get("/api/v1/events").expectStatus().isOk();
        assertThat(circuits.circuit("inventory-service").state()).isEqualTo("closed");
    }

    /** Ulaşılamayan servis önce 502 PLT-API-0001, devre açılınca beklemeden 503 PLT-API-0004. */
    @Test
    void anUnreachableServiceOpensItsCircuitAndOnlyItsOwn() {
        for (int i = 0; i < 5; i++) {
            get("/api/v1/bookings").expectStatus().isEqualTo(502);
        }

        unavailable("/api/v1/bookings");
        get("/api/v1/events").expectStatus().isOk();
    }

    /** Bekleme dolunca yarı açık: iki deneme isteği servise gider, başarılıysa devre kapanır. */
    @Test
    void theCircuitClosesAgainWhenTheServiceRecovers() throws InterruptedException {
        for (int i = 0; i < 5; i++) {
            get("/api/v1/events/fail").expectStatus().isEqualTo(500);
        }
        unavailable("/api/v1/events");

        Thread.sleep(Duration.ofMillis(1_200));

        get("/api/v1/events").expectStatus().isOk();
        get("/api/v1/events").expectStatus().isOk();
        assertThat(circuits.circuit("inventory-service").state()).isEqualTo("closed");
    }

    private void unavailable(String path) {
        get(path)
                .expectStatus()
                .isEqualTo(503)
                .expectHeader()
                .valueEquals(HttpHeaders.RETRY_AFTER, "1")
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-API-0004");
    }

    private RestTestClient.ResponseSpec get(String path) {
        return client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .exchange();
    }

    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
