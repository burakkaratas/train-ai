package com.reservation.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.web.ReservationExceptionHandler;
import com.reservation.platform.security.AuthenticatedUser;
import com.reservation.platform.security.TestApplication;
import com.reservation.platform.test.LogLines;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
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
 * Bir isteğin hata satırı, gerçek Keycloak token'ıyla (ADR-0018): log aracında kodla, kullanıcıyla ve izle bulunur.
 * Kullanıcının adı satırda yoktur.
 */
@SpringBootTest(classes = TestApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ExtendWith(OutputCaptureExtension.class)
class StructuredLoggingIT {

    /** W3C Trace Context örneğindeki değerler: https://www.w3.org/TR/trace-context/#examples-of-http-traceparent-headers */
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    private static final String USERNAME = "orhan";

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Test
    void serverErrorLineCarriesCodeUserAndTrace(CapturedOutput output) {
        String token = ReservationKeycloak.accessToken(USERNAME);
        AuthenticatedUser user = Objects.requireNonNull(client.get()
                .uri("/api/v1/me")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(AuthenticatedUser.class)
                .returnResult()
                .getResponseBody());

        client.get()
                .uri("/api/v1/errors/unexpected")
                .headers(headers -> headers.setBearerAuth(token))
                .header("traceparent", "00-" + TRACE_ID + "-00f067aa0ba902b7-01")
                .exchange()
                .expectStatus()
                .isEqualTo(500);

        List<JsonNode> lines = LogLines.from(output, ReservationExceptionHandler.class);
        // Biçimleyici bir alanı yazamazsa satır hiç çıkmaz; sebep yalnızca stderr'deki Logback hatasındadır.
        assertThat(lines).as("ERROR satırı yazılmadı, stderr'e bakın").hasSize(1);
        JsonNode line = lines.getFirst();
        assertThat(LogLines.text(line, "log.level")).isEqualTo("ERROR");
        // Yanıttaki errorCode ile aynı: kullanıcının ekran görüntüsündeki kod logda aranır.
        assertThat(LogLines.text(line, "errorCode")).isEqualTo("PLT-SYS-0001");
        // Yanıttaki traceId ile aynı: isteğin bütün servislerdeki satırları bu değerle bulunur.
        assertThat(LogLines.text(line, "trace.id")).isEqualTo(TRACE_ID);
        assertThat(LogLines.text(line, "span.id")).isNotBlank();
        // Yalnızca token'ın sub'ı; kullanıcı adı ve e-posta loga girmez.
        assertThat(LogLines.text(line, "user.id")).isEqualTo(user.id().toString());
        assertThat(line.toString()).doesNotContain(USERNAME);
        assertThat(LogLines.text(line, "error.type")).isEqualTo(IllegalStateException.class.getName());
    }

    /**
     * Biçimleyici katmanı (ADR-0060): hassas adlı alanın değeri satıra girmez, anahtar kalır. Kod kuralını StructuredLoggingIT
     * (her serviste) zorlar; bu test buradaki ikinci katı sınar.
     */
    @Test
    void sensitiveKeysAreMaskedByTheFormatter(CapturedOutput output) {
        Logger log = LoggerFactory.getLogger(StructuredLoggingIT.class);
        try (MDC.MDCCloseable _ =
                MDC.putCloseable("http.request.headers.authorization", "Bearer eyJhbGciOiJSUzI1NiJ9.secret")) {
            log.atInfo()
                    .addKeyValue("password", "hunter2")
                    .addKeyValue("card.number", "4111 1111 1111 1111")
                    .addKeyValue("customerEmail", "ayse@example.com")
                    .addKeyValue("booking.id", "b-1")
                    .log("Mask check");
        }

        // Bu logger Spring Boot'un açılış satırlarını da yazar ("Starting StructuredLoggingIT ..."); maske satırı
        // mesajıyla seçilir.
        JsonNode line = LogLines.from(output, StructuredLoggingIT.class).stream()
                .filter(l -> "Mask check".equals(LogLines.text(l, "message")))
                .findFirst()
                .orElseThrow();
        assertThat(LogLines.text(line, "password")).isEqualTo("****");
        // Üst ad hassas: "card" nesnesinin tamamı maskelenir, altındaki "number" hiç yazılmaz.
        assertThat(LogLines.text(line, "card")).isEqualTo("****");
        assertThat(LogLines.text(line, "customerEmail")).isEqualTo("****");
        assertThat(LogLines.text(line, "http.request.headers.authorization")).isEqualTo("****");
        assertThat(LogLines.text(line, "booking.id")).isEqualTo("b-1");
        assertThat(line.toString())
                .doesNotContain("hunter2")
                .doesNotContain("4111")
                .doesNotContain("example.com");
    }

    @Test
    void requestWithoutTokenHasNoUser(CapturedOutput output) {
        client.get().uri("/api/v1/errors/unexpected").exchange().expectStatus().isUnauthorized();

        assertThat(LogLines.of(output))
                .allSatisfy(line -> assertThat(LogLines.text(line, "user.id")).isNull());
    }
}
