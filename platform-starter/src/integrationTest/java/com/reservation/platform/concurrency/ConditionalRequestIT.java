package com.reservation.platform.concurrency;

import com.reservation.platform.security.TestApplication;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Koşullu istekler ve eşzamanlı değişiklik (ADR-0028), platformun test uygulamasında. Kaynağın güncel sürümü 3
 * ({@code ErrorScenarioController}); servisteki gerçek kilit ve sürüm inventory-service'in testlerinde.
 */
@SpringBootTest(classes = TestApplication.class, webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ConditionalRequestIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    private final String orhan = ReservationKeycloak.accessToken("orhan");

    /** If-Match isteğe bağlı: yoksa istek güncel sürüme uygulanır. Yanıt yeni sürümü ETag olarak taşır. */
    @Test
    void withoutIfMatchTheChangeApplies() {
        conditional(headers -> {}).expectStatus().isOk().expectHeader().valueEquals(HttpHeaders.ETAG, "\"4\"");
    }

    @ParameterizedTest(name = "If-Match: {0}")
    @ValueSource(strings = {"\"3\"", "*", "\"2\", \"3\"", "  \"3\"  "})
    void matchingVersionApplies(String ifMatch) {
        conditional(headers -> headers.set(HttpHeaders.IF_MATCH, ifMatch))
                .expectStatus()
                .isOk();
    }

    @Test
    void staleVersionIsPreconditionFailed() {
        conditional(headers -> headers.set(HttpHeaders.IF_MATCH, "\"2\""))
                .expectStatus()
                .isEqualTo(412)
                .expectHeader()
                .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-BUS-0002")
                .jsonPath("$.title")
                .isEqualTo("Ön koşul sağlanmadı")
                .jsonPath("$.detail")
                .isEqualTo("Kaynak siz okuduktan sonra değişti (If-Match: \"2\", güncel sürüm: \"3\")."
                        + " Güncel hâlini alıp yeniden deneyin.");
    }

    /** Zayıf etiket güçlü karşılaştırmada hiç tutmaz; bozuk başlık sessizce koşulsuz sayılmaz. */
    @ParameterizedTest(name = "If-Match: {0}")
    @ValueSource(strings = {"W/\"3\"", "3", "\"3", "\"abc\"", "\"3\" garbage", ""})
    void weakOrMalformedNeverMatches(String ifMatch) {
        conditional(headers -> headers.set(HttpHeaders.IF_MATCH, ifMatch))
                .expectStatus()
                .isEqualTo(412);
    }

    /** Kilit zaman aşımı ve sürüm çakışması 409 olur; veritabanının iç ayrıntısı yanıta sızmaz. */
    @Test
    void concurrentModificationIsConflict() {
        client.get()
                .uri("/api/v1/errors/concurrency")
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-BUS-0003")
                .jsonPath("$.detail")
                .isEqualTo("Kaynak şu anda başka bir istekle değiştiriliyor. Biraz sonra yeniden deneyin.");
    }

    private RestTestClient.ResponseSpec conditional(Consumer<HttpHeaders> ifMatch) {
        return client.post()
                .uri("/api/v1/errors/conditional")
                .headers(headers -> {
                    headers.setBearerAuth(orhan);
                    ifMatch.accept(headers);
                })
                .exchange();
    }
}
