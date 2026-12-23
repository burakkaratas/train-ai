package com.reservation.platform.error.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.security.TestApplication;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Hata modelinin bütün yolları, gerçek Keycloak token'larıyla (ADR-0016): bizim exception tiplerimiz, Spring MVC'nin
 * hataları, Spring Security'nin retleri ve beklenmeyen hatalar. Hepsi aynı biçimde ProblemDetail döner.
 */
@SpringBootTest(classes = TestApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ProblemDetailIT {

    /** Her hata yanıtında bulunan alanlar; ne eksik ne fazla. */
    private static final List<String> FIELDS = List.of("detail", "errorCode", "status", "title", "traceId");

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({
        "RULE_VIOLATION, 422, İşlenemeyen istek",
        "NOT_FOUND,      404, Bulunamadı",
        "ACCESS_DENIED,  403, Erişim reddedildi",
        "CONFLICT,       409, Çakışma",
        "PRECONDITION_FAILED, 412, Ön koşul sağlanmadı",
        "TOO_MANY_REQUESTS, 429, Çok fazla istek",
    })
    void businessReasonDecidesTheStatus(String reason, int status, String title) {
        Map<String, Object> body = problem(HttpMethod.GET, "/api/v1/errors/business/" + reason, "orhan", status);

        assertThat(body)
                .containsEntry("errorCode", "TST-BUS-0001")
                .containsEntry("title", title)
                .containsEntry("detail", "Test iş kuralı reddetti: " + reason);
    }

    @Test
    void validationExceptionIsBadRequestWithItsParameters() {
        assertThat(problem(HttpMethod.GET, "/api/v1/errors/validation", "orhan", 400))
                .containsEntry("errorCode", "TST-VAL-0001")
                .containsEntry("detail", "Değer geçersiz: 42");
    }

    /** Asıl hata (adres, port) yalnızca loga gider; RFC 9457 §5 ve OWASP: iç ayrıntı yanıta sızmaz. */
    @Test
    void apiCallFailureHidesTheCause() {
        Map<String, Object> body = problem(HttpMethod.GET, "/api/v1/errors/api-call", "orhan", 502);

        assertThat(body).containsEntry("errorCode", "TST-API-0001");
        assertThat(body.toString()).doesNotContain("10.0.0.7");
    }

    @Test
    void systemExceptionHidesItsParameters() {
        Map<String, Object> body = problem(HttpMethod.GET, "/api/v1/errors/system", "orhan", 500);

        assertThat(body).containsEntry("errorCode", "TST-SYS-0001").containsEntry("detail", "Test sistem hatası.");
        assertThat(body.toString()).doesNotContain("disk full");
    }

    @Test
    void unexpectedExceptionBecomesGenericServerError() {
        Map<String, Object> body = problem(HttpMethod.GET, "/api/v1/errors/unexpected", "orhan", 500);

        assertThat(body).containsEntry("errorCode", "PLT-SYS-0001").containsEntry("title", "Sunucu hatası");
        assertThat(body.toString()).doesNotContain("hunter2");
    }

    @Test
    void unreachableDownstreamIsBadGateway() {
        Map<String, Object> body = problem(HttpMethod.GET, "/api/v1/errors/unreachable", "orhan", 502);

        assertThat(body).containsEntry("errorCode", "PLT-API-0001");
        assertThat(body.toString()).doesNotContain("10.0.0.7");
    }

    /** Devre açıkken 503 ve {@code Retry-After} (ADR-0069): istemci ne kadar bekleyeceğini yanıttan okur. */
    @Test
    void anOpenCircuitIsServiceUnavailableWithRetryAfter() {
        client.get()
                .uri("/api/v1/errors/unavailable")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .exchange()
                .expectStatus()
                .isEqualTo(503)
                .expectHeader()
                .valueEquals(HttpHeaders.RETRY_AFTER, "7")
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-API-0004");
    }

    /**
     * İstek sınırı doldu (ADR-0077): 429 ve {@code Retry-After}; kesirli saniye yukarı yuvarlanır (4,2 s → 5), erken
     * gelen istek yine reddedilir.
     */
    @Test
    void aFullRateLimitIsTooManyRequestsWithRetryAfter() {
        client.get()
                .uri("/api/v1/errors/rate-limited")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .exchange()
                .expectStatus()
                .isEqualTo(429)
                .expectHeader()
                .valueEquals(HttpHeaders.RETRY_AFTER, "5")
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-BUS-0006")
                .jsonPath("$.title")
                .isEqualTo("Çok fazla istek");
    }

    /**
     * Handler Spring'in istemci tiplerini tanımaz (ADR-0053): çevrilmeden gelen hata beklenmeyen hatadır, 500. Bu bir
     * çeviri eksiğidir; mimari kural ({@code SPRING_CLIENT_ERRORS_ARE_TRANSLATED_AT_THE_SOURCE}) onu build'de yakalar.
     */
    @Test
    void anUntranslatedClientErrorIsUnexpected() {
        Map<String, Object> body = problem(HttpMethod.GET, "/api/v1/errors/untranslated", "orhan", 500);

        assertThat(body).containsEntry("errorCode", "PLT-SYS-0001");
        assertThat(body.toString()).doesNotContain("10.0.0.7");
    }

    @Test
    void codeMissingFromCatalogFallsBackToTheCode() {
        assertThat(problem(HttpMethod.GET, "/api/v1/errors/unknown-code", "orhan", 400))
                .containsEntry("detail", "TST-VAL-9999");
    }

    @Test
    void invalidBodyListsEveryField() {
        Map<String, Object> body = client.post()
                .uri("/api/v1/errors/validated")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"name\":\"\",\"capacity\":0}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(body)).containsEntry("errorCode", "PLT-VAL-0001");
        assertThat(fields(body)).containsExactlyInAnyOrder("name", "capacity");
    }

    @Test
    void invalidParameterIsListedToo() {
        Map<String, Object> body = problem(HttpMethod.GET, "/api/v1/errors/limited?limit=500", "orhan", 400);

        assertThat(body).containsEntry("errorCode", "PLT-VAL-0001");
        assertThat(fields(body)).containsExactly("limit");
    }

    @Test
    void unreadableBodyHidesSpringsMessage() {
        Map<String, Object> body = client.post()
                .uri("/api/v1/errors/validated")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"name\":")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(body)).containsEntry("errorCode", "PLT-VAL-0002");
        assertThat(body.keySet()).containsExactlyInAnyOrderElementsOf(FIELDS);
    }

    @Test
    void aValueOfTheWrongTypeIsAnUnreadableBody() {
        // Platformun JSON politikası (ADR-0071): 2.5 tamsayı alana kesilerek girmez, doğrulamaya da ulaşmaz.
        Map<String, Object> body = client.post()
                .uri("/api/v1/errors/validated")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"name\":\"Sahne\",\"capacity\":2.5}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(body)).containsEntry("errorCode", "PLT-VAL-0002");
    }

    @Test
    void unknownPathIsNotFound() {
        assertThat(problem(HttpMethod.GET, "/api/v1/nowhere", "orhan", 404)).containsEntry("errorCode", "PLT-VAL-0005");
    }

    @Test
    void wrongMethodKeepsTheAllowHeader() {
        client.delete()
                .uri("/api/v1/me")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .exchange()
                .expectStatus()
                .isEqualTo(405)
                .expectHeader()
                .exists(HttpHeaders.ALLOW)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-VAL-0006")
                .jsonPath("$.detail")
                .isEqualTo("Bu adres DELETE yöntemini desteklemiyor.");
    }

    /**
     * {@code @PreAuthorize} reddi önce MVC'nin exception handler'ına gelir. Handler onu güvenlik zincirine geri
     * bırakmasaydı, genel {@code Exception} handler'ı onu 500'e çevirirdi.
     */
    @Test
    void roleDenialStaysForbiddenWithBearerHeader() {
        Map<String, Object> body = client.get()
                .uri("/api/v1/provider-area")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .value(HttpHeaders.WWW_AUTHENTICATE, value -> assertThat(value).contains("insufficient_scope"))
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(body)).containsEntry("errorCode", "PLT-SEC-0002");
        assertThat(body.keySet()).containsExactlyInAnyOrderElementsOf(FIELDS);
    }

    @Test
    void invalidTokenIsUnauthorizedWithBearerHeader() {
        client.get()
                .uri("/api/v1/me")
                .headers(headers -> headers.setBearerAuth("not-a-jwt"))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .value(HttpHeaders.WWW_AUTHENTICATE, value -> assertThat(value).contains("invalid_token"))
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-SEC-0001");
    }

    /** Güvenlik zincirinin elle yazdığı gövde ile MVC'nin yazdığı gövde aynı alanlara sahip. */
    @Test
    void securityAndMvcWriteTheSameFields() {
        Map<String, Object> fromSecurity = client.get()
                .uri("/api/v1/me")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();
        Map<String, Object> fromMvc = problem(HttpMethod.GET, "/api/v1/nowhere", "orhan", 404);

        assertThat(Objects.requireNonNull(fromSecurity).keySet()).containsExactlyInAnyOrderElementsOf(FIELDS);
        assertThat(fromMvc.keySet()).containsExactlyInAnyOrderElementsOf(FIELDS);
        assertThat((String) fromMvc.get("traceId")).matches("[0-9a-f]{32}");
    }

    // --- Dil (ADR-0017). john'un profil dili en, orhan'ınki ve ayse'ninki tr (infra/keycloak realm dosyası). ---

    /** Profildeki dil başlıktan önce gelir: john Türkçe istese de profili İngilizce. */
    @ParameterizedTest(name = "{0} + Accept-Language {1} -> {2}")
    @CsvSource({
        "john,  tr, en, A test business rule rejected it: CONFLICT, Conflict",
        "orhan, en, tr, Test iş kuralı reddetti: CONFLICT,          Çakışma",
    })
    void profileLanguageDecidesTheResponseLanguage(
            String username, String acceptLanguage, String contentLanguage, String detail, String title) {
        client.get()
                .uri("/api/v1/errors/business/CONFLICT")
                .headers(headers -> {
                    headers.setBearerAuth(ReservationKeycloak.accessToken(username));
                    headers.set(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage);
                })
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectHeader()
                .valueEquals(HttpHeaders.CONTENT_LANGUAGE, contentLanguage)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(detail)
                .jsonPath("$.title")
                .isEqualTo(title)
                // Makinenin okuduğu alanlar çevrilmez.
                .jsonPath("$.errorCode")
                .isEqualTo("TST-BUS-0001");
    }

    /**
     * Alan mesajları da aynı dilde ve katalogdan: Hibernate Validator'ın kendi metni ("must not be blank") ya da
     * başka bir dil ("darf nicht leer sein") gelmez. Her alan kısıtın kodunu taşır.
     */
    @Test
    void fieldErrorsAreInTheResponseLanguageWithCodes() {
        Map<String, Object> english = client.post()
                .uri("/api/v1/errors/validated")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("john")))
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"name\":\"\",\"capacity\":0}")
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(errors(english))
                .containsExactlyInAnyOrder(
                        Map.of("field", "name", "code", "PLT-VAL-0103", "message", "Must not be blank."),
                        Map.of("field", "capacity", "code", "PLT-VAL-0110", "message", "Must be greater than zero."));
        assertThat(Objects.requireNonNull(english))
                .containsEntry("detail", "Some fields of the request are invalid. See the errors list for details.");
    }

    @Test
    void parameterErrorsCarryTheConstraintsValue() {
        assertThat(errors(problem(HttpMethod.GET, "/api/v1/errors/limited?limit=500", "orhan", 400)))
                .containsExactly(
                        Map.of("field", "limit", "code", "PLT-VAL-0107", "message", "100 ya da daha küçük olmalı."));
        assertThat(errors(problem(HttpMethod.GET, "/api/v1/errors/limited?limit=500", "john", 400)))
                .containsExactly(Map.of(
                        "field", "limit", "code", "PLT-VAL-0107", "message", "Must be less than or equal to 100."));
    }

    /** 403 güvenlik zincirinde, MVC'den önce yazılır; dil yine profilden gelir. */
    @Test
    void securityRejectionIsTranslatedToo() {
        client.get()
                .uri("/api/v1/provider-area")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("john")))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .valueEquals(HttpHeaders.CONTENT_LANGUAGE, "en")
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo("Forbidden")
                .jsonPath("$.detail")
                .isEqualTo("You are not allowed to perform this operation.");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> errors(@Nullable Map<String, Object> body) {
        return (List<Map<String, Object>>)
                Objects.requireNonNull(Objects.requireNonNull(body).get("errors"));
    }

    private Map<String, Object> problem(HttpMethod method, String uri, String username, int status) {
        Map<String, Object> body = client.method(method)
                .uri(uri)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken(username)))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(body);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> fields(Map<String, Object> body) {
        return ((List<Map<String, Object>>) Objects.requireNonNull(body.get("errors")))
                .stream()
                        .map(error -> Objects.requireNonNull(error.get("field")))
                        .toList();
    }
}
