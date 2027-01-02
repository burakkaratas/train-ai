package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.catalog.CachingErrorMessageStore;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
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

    /** Yönetici (ADMIN). */
    private final String ada = ReservationKeycloak.accessToken("ada");

    @AfterEach
    void removeOverrides() {
        jdbc.update("delete from error_message");
        store.changed();
    }

    /**
     * Platformun migration'ı servisinkilerden ayrı geçmişte: başlangıç satırı (0), hata mesajı tablosu (1),
     * tekrarlanabilir istek tablosu (2, ADR-0047), Quartz'ın tabloları (3, ADR-0044), outbox tablosu (4, ADR-0075) ve
     * denetim kaydı (5, ADR-0088).
     */
    @Test
    void platformMigrationsHaveTheirOwnHistory() {
        assertThat(jdbc.queryForList(
                        "select version from platform_schema_history where success order by installed_rank",
                        String.class))
                .containsExactly("0", "1", "2", "3", "4", "5", "6");
    }

    /** Değişiklik ve silme denetim kaydı bırakır (ADR-0088): önce ve sonra, mesajın kendisi. */
    @Test
    void adminChangesAMessageWithoutRedeploying() {
        long since = lastAuditRecord();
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
        assertThat(auditRecordsSince(since))
                .containsExactly(
                        "error-message.put|success|PLT-SEC-0001/tr|-|-|Önce giriş yapın; token''ınız yok.",
                        "error-message.delete|success|PLT-SEC-0001/tr|-|Önce giriş yapın; token''ınız yok.|-");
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
        long hits = gets("hit");
        long misses = gets("miss");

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
        long since = lastAuditRecord();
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
        // Rolü olmayanın denemesi kapıda kalır: güvenlik logunda, denetimde değil.
        assertThat(auditRecordsSince(since)).isEmpty();
    }

    @Test
    void invalidChangesAreRejected() {
        long since = lastAuditRecord();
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
        // Reddedilen deneme kalır: kimin, neyi, neden.
        assertThat(auditRecordsSince(since))
                .containsExactly(
                        "error-message.put|failure|PLT-SEC-0001/tr|PLT-VAL-0009|-|-",
                        "error-message.put|failure|XYZ-BUS-0001/tr|PLT-BUS-0001|-|-");
    }

    private RestTestClient.ResponseSpec put(String code, String locale, String message) {
        return client.put()
                .uri(API + "/{code}/{locale}", code, locale)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("message", message))
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange();
    }

    private long lastAuditRecord() {
        return Objects.requireNonNull(jdbc.queryForObject("select coalesce(max(id), 0) from audit_event", Long.class));
    }

    /** Denetim satırları: eylem, sonuç, hedef, hata kodu, önceki ve sonraki mesaj ({@code -} boş). */
    private List<@Nullable String> auditRecordsSince(long since) {
        return jdbc.queryForList("""
                        select action || '|' || outcome || '|' || target_id || '|' || coalesce(error_code, '-') || '|'
                               || coalesce(before_state ->> 'message', '-') || '|' || coalesce(after_state ->> 'message', '-')
                        from audit_event where id > ? and actor_name = 'ada' order by id""", String.class, since);
    }

    /** Önbelleğin isabet ("hit") ya da kaçırma ("miss") sayısı ({@code recordStats}, ADR-0027). */
    private long gets(String result) {
        var stats = store.cache().stats();
        return result.equals("hit") ? stats.hitCount() : stats.missCount();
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
