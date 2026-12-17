package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.bind.annotation.ControllerAdvice;

/**
 * Her servisin hata yanıtı aynı biçimde (ADR-0016). Servis bu sınıfı boş bir alt sınıfla çalıştırır:
 *
 * <pre>{@code
 * class ErrorModelIT extends AbstractErrorModelIT {}
 * }</pre>
 *
 * <p>Keycloak gerekmez: token'sız istek, güvenlik zincirinde ProblemDetail ile reddedilir. Bu yanıtın biçimi
 * MVC'nin yazdığıyla aynıdır; ikisinin aynı alanları ürettiğini platform-starter'ın {@code ProblemDetailIT} testi
 * denetler.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
public abstract class AbstractErrorModelIT {

    /** W3C Trace Context örneğindeki değerler: https://www.w3.org/TR/trace-context/#examples-of-http-traceparent-headers */
    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    private static final String TRACEPARENT = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";

    @Autowired
    protected RestTestClient client;

    @Autowired
    protected ApplicationContext context;

    @Test
    void rejectionWithoutTokenIsProblemDetail() {
        Map<String, Object> body = client.get()
                .uri("/api/v1/error-model")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                // Başlık yok: varsayılan dil.
                .expectHeader()
                .valueEquals(HttpHeaders.CONTENT_LANGUAGE, "tr")
                // Gövde eklendi ama RFC 6750 başlığı yerinde: OAuth istemcileri onu okur.
                .expectHeader()
                .value(HttpHeaders.WWW_AUTHENTICATE, value -> assertThat(value).startsWith("Bearer"))
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(body)
                .containsEntry("status", 401)
                .containsEntry("errorCode", "PLT-SEC-0001")
                .containsEntry("title", "Kimlik doğrulanamadı")
                .containsKeys("detail", "traceId")
                .doesNotContainKeys("type", "instance");
    }

    /**
     * Dil (ADR-0017): token yoksa dil {@code Accept-Language} başlığından gelir; desteklenmeyen dil varsayılana
     * (Türkçe) düşer. Yanıtın dili {@code Content-Language} başlığındadır; {@code errorCode} hiçbir dilde değişmez.
     */
    @ParameterizedTest(name = "Accept-Language \"{0}\" -> {1}")
    @CsvSource(
            quoteCharacter = '"',
            value = {
                "en-GB;q=0.9,   en, Unauthorized,         This request requires a valid access token.",
                "\"de, en;q=0.5\", en, Unauthorized,         This request requires a valid access token.",
                "de,            tr, Kimlik doğrulanamadı, Bu istek geçerli bir erişim token'ı gerektirir.",
                "tr,            tr, Kimlik doğrulanamadı, Bu istek geçerli bir erişim token'ı gerektirir.",
            })
    void rejectionFollowsTheRequestedLanguage(String acceptLanguage, String language, String title, String detail) {
        client.get()
                .uri("/api/v1/error-model")
                .header(HttpHeaders.ACCEPT_LANGUAGE, acceptLanguage)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .valueEquals(HttpHeaders.CONTENT_LANGUAGE, language)
                .expectBody()
                .jsonPath("$.title")
                .isEqualTo(title)
                .jsonPath("$.detail")
                .isEqualTo(detail)
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-SEC-0001");
    }

    /** İstek bir {@code traceparent} başlığıyla gelirse (ör. gateway'den) yanıttaki traceId aynı iz olur. */
    @Test
    void traceIdContinuesTheCallersTrace() {
        client.get()
                .uri("/api/v1/error-model")
                .header("traceparent", TRACEPARENT)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .jsonPath("$.traceId")
                .isEqualTo(TRACE_ID);
    }

    /**
     * Hata yanıtını yalnızca platform-starter yazar; servis kendi {@code @ControllerAdvice}'ını eklememiş. Platformun
     * birden çok işleyicisi olabilir (ör. veritabanı olan serviste eşzamanlı değişiklik, ADR-0028); hepsi aynı pakette.
     */
    @Test
    void onlyThePlatformHandlesErrors() {
        assertThat(context.getBeansWithAnnotation(ControllerAdvice.class).values())
                .extracting(bean -> bean.getClass().getName())
                .filteredOn(name -> name.startsWith("com.reservation."))
                .contains("com.reservation.platform.error.web.ReservationExceptionHandler")
                .allMatch(name -> name.startsWith("com.reservation.platform.error.web."));
    }
}
