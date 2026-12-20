package com.reservation.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.logging.SecurityEvent;
import com.reservation.platform.test.LogLines;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authorization.event.AuthorizationDeniedEvent;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import tools.jackson.databind.JsonNode;

/**
 * Reddedilen istek bir Spring Security olayı yayınlar, platformun dinleyicisi onu loglar (ADR-0043). Üç ret, üç ayrı
 * kaynak: token'sız istek filtre zincirinde, geçersiz token kimlik doğrulamada, yetmeyen rol method security'de.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ExtendWith(OutputCaptureExtension.class)
class SecurityEventsIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    Recorder recorder;

    @BeforeEach
    void clear() {
        recorder.events.clear();
    }

    @Test
    void aRequestWithoutATokenIsDeniedInTheFilterChain(CapturedOutput output) {
        client.get().uri("/api/v1/me").exchange().expectStatus().isUnauthorized();

        assertThat(recorder.names()).containsExactly("AuthorizationDeniedEvent");
        JsonNode line = only(output);
        assertThat(LogLines.text(line, "event.action")).isEqualTo(SecurityEvent.AUTHZ_FAIL.action());
        assertThat(LogLines.text(line, "url.path")).isEqualTo("/api/v1/me");
        // Güvenlik türü (ADR-0060): Collector bu etiketten log_type="security" türetir.
        assertThat(line.get("tags")).isNotNull();
        assertThat(line.get("tags").toString()).isEqualTo("[\"security\"]");
        assertThat(LogLines.text(line, "event.outcome")).isEqualTo("failure");
        assertThat(LogLines.text(line, "message")).startsWith("Authorization denied for anonymous");
    }

    @Test
    void anInvalidTokenFailsAuthentication(CapturedOutput output) {
        client.get()
                .uri("/api/v1/me")
                .headers(headers -> headers.setBearerAuth("not-a-token"))
                .exchange()
                .expectStatus()
                .isUnauthorized();

        assertThat(recorder.names()).containsExactly("AuthenticationFailureBadCredentialsEvent");
        JsonNode line = only(output);
        assertThat(LogLines.text(line, "event.action")).isEqualTo(SecurityEvent.AUTHN_LOGIN_FAIL.action());
        assertThat(LogLines.text(line, "log.level")).isEqualTo("WARN");
        // Token loga girmez; exception setCause ile error.* alanlarında, mesaj sabit (ADR-0060).
        assertThat(LogLines.text(line, "message")).isEqualTo("Authentication failed");
        assertThat(LogLines.text(line, "error.type")).isNotBlank();
        assertThat(line.toString()).doesNotContain("not-a-token");
    }

    /** Yayıncıyı platform tanımlar: yoksa method security reddi yayınlamaz, satır da çıkmaz. */
    @Test
    void aMissingRoleIsDeniedByMethodSecurity(CapturedOutput output) {
        client.get()
                .uri("/api/v1/admin-area")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isForbidden();

        assertThat(recorder.names()).containsExactly("AuthorizationDeniedEvent");
        JsonNode line = only(output);
        assertThat(LogLines.text(line, "event.action")).isEqualTo(SecurityEvent.AUTHZ_FAIL.action());
        assertThat(LogLines.text(line, "code.function")).isEqualTo("TestController.adminArea");
        assertThat(LogLines.text(line, "message")).contains("hasRole('ADMIN')");
        // Token doğrulandı: satırda kullanıcının kimliği (sub) var, adı yok.
        assertThat(LogLines.text(line, "user.id")).isNotBlank();
        assertThat(line.toString()).doesNotContain("ayse");
    }

    @Test
    void anAllowedRequestPublishesNothing(CapturedOutput output) {
        client.get()
                .uri("/api/v1/customer-area")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isOk();

        assertThat(recorder.names()).isEmpty();
        assertThat(LogLines.from(output, SecurityEventLogger.class)).isEmpty();
    }

    private static JsonNode only(CapturedOutput output) {
        List<JsonNode> lines = LogLines.from(output, SecurityEventLogger.class);
        assertThat(lines).as("SecurityEventLogger satırı").hasSize(1);
        return lines.getFirst();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Events {
        @Bean
        Recorder recorder() {
            return new Recorder();
        }
    }

    /** Sunucunun thread'lerinde yayınlanan olaylar: {@code @RecordApplicationEvents} yalnızca test thread'ini görür. */
    static final class Recorder {
        final List<ApplicationEvent> events = new CopyOnWriteArrayList<>();

        @EventListener
        void on(AbstractAuthenticationFailureEvent event) {
            events.add(event);
        }

        @EventListener
        void on(AuthorizationDeniedEvent<?> event) {
            events.add(event);
        }

        List<String> names() {
            return events.stream()
                    .map(event -> event.getClass().getSimpleName())
                    .toList();
        }
    }
}
