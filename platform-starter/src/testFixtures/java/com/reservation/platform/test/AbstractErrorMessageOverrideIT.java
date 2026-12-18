package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.catalog.CachingErrorMessageStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Hata mesajını deploy etmeden değiştirmek (ADR-0026), uçtan uca: gerçek Keycloak token'ı, gerçek PostgreSQL,
 * platformun kendi migration'ı. Veritabanı olan her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class ErrorMessageOverrideIT extends AbstractErrorMessageOverrideIT {}
 * }</pre>
 *
 * <p>Değiştirilen mesaj her serviste olan bir platform kodu: token'sız istek ({@code PLT-SEC-0001}, 401). Değişiklik
 * hemen görünür, silinince dosyadaki mesaj geri gelir. Tablo servis belleğinde önbelleklidir (ADR-0027): hata yanıtı
 * tabloyu okumaz.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
public abstract class AbstractErrorMessageOverrideIT {

    private static final String API = "/api/v1/admin/error-messages";
    private static final String AUTHENTICATION_REQUIRED = "PLT-SEC-0001";
    private static final String FILE_MESSAGE_TR = "Bu istek geçerli bir erişim token'ı gerektirir.";
    private static final String FILE_MESSAGE_EN = "This request requires a valid access token.";

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    protected RestTestClient client;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected CachingErrorMessageStore store;

    @Autowired
    protected MeterRegistry meters;

    /** Yönetici (ADMIN). */
    private final String ada = ReservationKeycloak.accessToken("ada");

    @AfterEach
    void removeOverrides() {
        jdbc.update("delete from error_message");
        store.changed();
    }

    /**
     * Platformun migration'ı servisinkilerden ayrı geçmişte: başlangıç satırı (0), hata mesajı tablosu (1),
     * tekrarlanabilir istek tablosu (2, ADR-0047) ve Quartz'ın tabloları (3, ADR-0044).
     */
    @Test
    void platformMigrationsHaveTheirOwnHistory() {
        assertThat(jdbc.queryForList(
                        "select version from platform_schema_history where success order by installed_rank",
                        String.class))
                .containsExactly("0", "1", "2", "3");
    }

    @Test
    void adminChangesAMessageWithoutRedeploying() {
        assertUnauthenticatedDetail("tr", FILE_MESSAGE_TR);

        put(AUTHENTICATION_REQUIRED, "tr", "Önce giriş yapın; token''ınız yok.")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.message")
                .isEqualTo("Önce giriş yapın; token''ınız yok.");

        // MessageFormat: iki kesme işareti yanıtta tek olur. Değişiklik yalnızca Türkçe.
        assertUnauthenticatedDetail("tr", "Önce giriş yapın; token'ınız yok.");
        assertUnauthenticatedDetail("en", FILE_MESSAGE_EN);
        client.get()
                .uri(API)
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1)
                .jsonPath("$[0].code")
                .isEqualTo(AUTHENTICATION_REQUIRED);

        client.delete()
                .uri(API + "/{code}/{locale}", AUTHENTICATION_REQUIRED, "tr")
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertUnauthenticatedDetail("tr", FILE_MESSAGE_TR);
    }

    /**
     * Tabloya API'yi atlayarak yazılan satır (başka bir servis kopyası, elle SQL): önbellekteki kopya yenilenene kadar
     * görünmez. Hata yanıtları önbellekten: isabet artar, kaçırma artmaz. Yenileme süresi beklenmez: elle SQL'den sonra
     * {@code changed()} çağrılır, kopyalar atılır (ADR-0030, {@code AbstractSharedErrorMessageCopyIT}).
     */
    @Test
    void errorResponsesReadTheCacheNotTheTable() {
        // Taze kopya: bağlam önceki testlerden kalmış olabilir, yenileme süresi test sırasında dolmasın.
        store.changed();
        assertUnauthenticatedDetail("tr", FILE_MESSAGE_TR);
        double hits = gets("hit");
        double misses = gets("miss");

        jdbc.update(
                "insert into error_message (code, locale, message, updated_by) values (?, ?, ?, gen_random_uuid())",
                AUTHENTICATION_REQUIRED,
                "tr",
                "Başka bir kopyadan değişiklik.");
        assertUnauthenticatedDetail("tr", FILE_MESSAGE_TR);
        assertUnauthenticatedDetail("tr", FILE_MESSAGE_TR);
        assertThat(gets("hit")).isGreaterThanOrEqualTo(hits + 2);
        assertThat(gets("miss")).isEqualTo(misses);

        store.changed();
        assertUnauthenticatedDetail("tr", "Başka bir kopyadan değişiklik.");
    }

    @Test
    void onlyAdminsChangeMessages() {
        client.put()
                .uri(API + "/{code}/{locale}", AUTHENTICATION_REQUIRED, "tr")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("message", "Yetkisiz değişiklik"))
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("orhan")))
                .exchange()
                .expectStatus()
                .isForbidden();
        assertThat(jdbc.queryForObject("select count(*) from error_message", Integer.class))
                .isZero();
    }

    @Test
    void invalidChangesAreRejected() {
        put(AUTHENTICATION_REQUIRED, "tr", "Kapanmayan {0")
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-VAL-0009");
        put("XYZ-BUS-0001", "tr", "Uydurma")
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-BUS-0001");
        assertThat(jdbc.queryForObject("select count(*) from error_message", Integer.class))
                .isZero();
    }

    private RestTestClient.ResponseSpec put(String code, String locale, String message) {
        return client.put()
                .uri(API + "/{code}/{locale}", code, locale)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("message", message))
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange();
    }

    private double gets(String result) {
        return meters.get("cache.gets")
                .tag("cache", CachingErrorMessageStore.CACHE_NAME)
                .tag("result", result)
                .functionCounter()
                .count();
    }

    private void assertUnauthenticatedDetail(String language, String detail) {
        client.get()
                .uri(API)
                .header(HttpHeaders.ACCEPT_LANGUAGE, language)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(detail);
    }
}
