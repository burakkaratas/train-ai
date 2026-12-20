package com.reservation.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.security.TestApplication;
import com.reservation.platform.test.LogLines;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.List;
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
 * Erişim logu (ADR-0060): açıkken istek başına tek satır, istek bitince, alanlarıyla. Gateway bunu açar; burada
 * platformun test uygulamasında açılır.
 */
@SpringBootTest(
        classes = TestApplication.class,
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "reservation.logging.access-log=true")
@AutoConfigureRestTestClient
@ExtendWith(OutputCaptureExtension.class)
class AccessLogIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Test
    void aHandledRequestIsOneAccessLineWithRouteUserAndDuration(CapturedOutput output) {
        String token = ReservationKeycloak.accessToken("ayse");

        client.get()
                .uri("/api/v1/me?verbose=true")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();

        JsonNode line = only(output);
        assertThat(line.get("tags").toString()).isEqualTo("[\"access\"]");
        assertThat(LogLines.text(line, "event.action")).isEqualTo(AccessLogFilter.ACTION);
        assertThat(LogLines.text(line, "event.outcome")).isEqualTo("success");
        assertThat(LogLines.text(line, "http.request.method")).isEqualTo("GET");
        assertThat(LogLines.text(line, "http.response.status_code")).isEqualTo("200");
        // Sorgu dizgesi yok: parametreler sır taşıyabilir.
        assertThat(LogLines.text(line, "url.path")).isEqualTo("/api/v1/me");
        assertThat(LogLines.text(line, "http.route")).isEqualTo("/api/v1/me");
        assertThat(line.at("/event/duration").asLong()).isPositive();
        assertThat(LogLines.text(line, "user.id"))
                .isEqualTo(ReservationKeycloak.subject(token).toString());
        assertThat(LogLines.text(line, "trace.id")).isNotBlank();
        assertThat(LogLines.text(line, "message")).isEqualTo(AccessLogFilter.MESSAGE);
    }

    @Test
    void aFailedRequestCarriesTheErrorCode(CapturedOutput output) {
        client.get()
                .uri("/api/v1/errors/unexpected")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isEqualTo(500);

        JsonNode line = only(output);
        assertThat(LogLines.text(line, "event.outcome")).isEqualTo("failure");
        assertThat(LogLines.text(line, "http.response.status_code")).isEqualTo("500");
        assertThat(LogLines.text(line, "errorCode")).isEqualTo("PLT-SYS-0001");
    }

    /** Güvenlik zincirinin reddi de bir erişim satırıdır: kodu var, kullanıcısı yok. */
    @Test
    void aRejectedRequestHasTheCodeAndNoUser(CapturedOutput output) {
        client.get().uri("/api/v1/me").exchange().expectStatus().isUnauthorized();

        JsonNode line = only(output);
        assertThat(LogLines.text(line, "http.response.status_code")).isEqualTo("401");
        assertThat(LogLines.text(line, "errorCode")).isEqualTo("PLT-SEC-0001");
        assertThat(LogLines.text(line, "user.id")).isNull();
    }

    @Test
    void healthProbesAreNotLogged(CapturedOutput output) {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();

        assertThat(LogLines.from(output, AccessLogFilter.class)).isEmpty();
    }

    private static JsonNode only(CapturedOutput output) {
        List<JsonNode> lines = LogLines.awaitFrom(output, AccessLogFilter.class);
        assertThat(lines).as("istek başına tek erişim satırı").hasSize(1);
        return lines.getFirst();
    }
}
