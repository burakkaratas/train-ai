package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.logging.SecurityEvent;
import com.reservation.platform.ratelimit.RateLimiter;
import com.reservation.platform.test.LogLines;
import com.reservation.platform.test.ReservationKeycloak;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

/**
 * Gateway'in istek sınırı (ADR-0077), gerçek Redis'te: çağıran başına (token'ın {@code sub}'ı) dakikada 3 istek. Aşan
 * 429 {@code PLT-BUS-0006} ve {@code Retry-After} alır, servise gitmez.
 *
 * <p>Saat sabit ve bir gün ileride, dakikanın 20. saniyesinde: pencerenin bitişi Redis'in saatinden ileride (yoksa anahtar
 * yazıldığı anda silinirdi), {@code Retry-After} her koşuda 40 saniye. Her koşu yeni bir pencerede.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"reservation.rate-limit.policies.api.limit=3", "reservation.rate-limit.policies.api.window=1m"})
@AutoConfigureRestTestClient
@Import(RateLimitIT.FixedClock.class)
@ExtendWith(OutputCaptureExtension.class)
class RateLimitIT {

    static final RecordingBackend BACKEND = RecordingBackend.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("services.inventory-service.url", BACKEND::url);
        registry.add("services.booking-service.url", BACKEND::url);
    }

    @Autowired
    RestTestClient client;

    @AfterAll
    static void stopBackend() {
        BACKEND.stop();
    }

    @Test
    void theRequestAfterTheLimitIsTooManyRequestsAndDoesNotReachTheService(CapturedOutput output) {
        String token = ReservationKeycloak.accessToken("ayse");
        for (int i = 0; i < 3; i++) {
            get("/api/v1/events/ayse", token).expectStatus().isOk();
        }

        get("/api/v1/events/ayse", token)
                .expectStatus()
                .isEqualTo(429)
                .expectHeader()
                .valueEquals(HttpHeaders.RETRY_AFTER, "40")
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-BUS-0006");
        get("/api/v1/events/ayse", token).expectStatus().isEqualTo(429);
        assertThat(BACKEND.count("/api/v1/events/ayse")).isEqualTo(3);

        // ADR-0060: iki ret, bir güvenlik satırı (pencerede bir kez); kullanıcının kimliği var, adı yok.
        List<JsonNode> lines = LogLines.from(output, RateLimiter.class);
        assertThat(lines).hasSize(1);
        JsonNode line = lines.getFirst();
        assertThat(LogLines.text(line, "event.action")).isEqualTo(SecurityEvent.EXCESS_RATE_LIMIT_EXCEEDED.action());
        assertThat(line.get("tags").toString()).isEqualTo("[\"security\"]");
        assertThat(LogLines.text(line, "rate_limit.policy")).isEqualTo("api");
        assertThat(LogLines.text(line, "rate_limit.limit")).isEqualTo("3");
        assertThat(LogLines.text(line, "user.id")).isNotBlank();
        assertThat(line.toString()).doesNotContain("ayse");
    }

    /** Sınır çağıran başına, rota başına değil: aynı kullanıcının iki servise giden istekleri aynı sayaçta. */
    @Test
    void theLimitIsPerCallerAcrossRoutes() {
        String john = ReservationKeycloak.accessToken("john");
        get("/api/v1/events/john", john).expectStatus().isOk();
        get("/api/v1/bookings/john", john).expectStatus().isOk();
        get("/api/v1/events/john", john).expectStatus().isOk();

        get("/api/v1/bookings/john", john).expectStatus().isEqualTo(429);
        get("/api/v1/events/zeynep", ReservationKeycloak.accessToken("zeynep"))
                .expectStatus()
                .isOk();
    }

    /** Sınır yalnızca API rotalarında: belge rotası ({@code /v3/api-docs/...}) sayılmaz, sınırın üstünde de geçer. */
    @Test
    void onlyApiRoutesAreLimited() {
        String ada = ReservationKeycloak.accessToken("ada");
        for (int i = 0; i < 5; i++) {
            get("/v3/api-docs/inventory-service", ada).expectStatus().isOk();
        }

        get("/api/v1/events/ada", ada).expectStatus().isOk();
    }

    private RestTestClient.ResponseSpec get(String path, String token) {
        return client.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {

        @Bean
        Clock rateLimitClock() {
            Instant now = Instant.now()
                    .plus(1, ChronoUnit.DAYS)
                    .truncatedTo(ChronoUnit.MINUTES)
                    .plusSeconds(20);
            return Clock.fixed(now, ZoneOffset.UTC);
        }
    }
}
