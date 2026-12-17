package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.catalog.CachingErrorMessageStore;
import com.reservation.platform.error.catalog.ErrorMessageOverride;
import com.reservation.platform.error.catalog.ErrorMessageSnapshot;
import com.reservation.platform.error.catalog.ErrorMessageStore;
import com.reservation.platform.error.catalog.JdbcErrorMessageStore;
import com.reservation.platform.error.catalog.MessageKey;
import com.reservation.platform.error.catalog.RedisErrorMessageSnapshot;
import com.reservation.platform.redis.RedisNamespace;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Hata kataloğunun servis kopyaları arasında paylaşılan kopyası ve değişiklik duyurusu (ADR-0030), gerçek Redis ve
 * gerçek PostgreSQL ile. Veritabanı ve Redis olan her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class SharedErrorMessageCopyIT extends AbstractSharedErrorMessageCopyIT {}
 * }</pre>
 *
 * <p>"Başka bir servis kopyası" testte aynı Redis'e bağlı ikinci bir {@link RedisErrorMessageSnapshot}'tır: gerçek bir
 * kopyanın yaptığı da tam olarak budur.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
public abstract class AbstractSharedErrorMessageCopyIT {

    private static final String API = "/api/v1/admin/error-messages";
    private static final String AUTHENTICATION_REQUIRED = "PLT-SEC-0001";
    private static final String FILE_MESSAGE_TR = "Bu istek geçerli bir erişim token'ı gerektirir.";
    private static final Duration DEADLINE = Duration.ofSeconds(10);

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    protected RestTestClient client;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected StringRedisTemplate redis;

    @Autowired
    protected RedisNamespace namespace;

    @Autowired
    protected CachingErrorMessageStore store;

    @Autowired
    @Qualifier("reservationErrorMessageListenerContainer")
    protected RedisMessageListenerContainer listeners;

    /** Yönetici (ADMIN). */
    private final String ada = ReservationKeycloak.accessToken("ada");

    private String messages;
    private String generation;

    @BeforeEach
    void keys() {
        messages = namespace.key("errors", "messages");
        generation = namespace.key("errors", "generation");
        store.changed();
    }

    @AfterEach
    void removeOverrides() {
        jdbc.sql("delete from error_message").update();
        store.changed();
    }

    /** İlk hata yanıtı tabloyu okur ve Redis'e yazar; değişikliği olmayan tablo da bir kopyadır, süresi vardır. */
    @Test
    void theFirstLoadFillsTheSharedCopy() {
        assertThat(redis.hasKey(messages)).isFalse();

        assertUnauthenticatedDetail(FILE_MESSAGE_TR);

        assertThat(redis.<String, String>opsForHash().entries(messages)).containsOnlyKeys("#");
        assertThat(redis.getExpire(messages, TimeUnit.SECONDS)).isPositive().isLessThanOrEqualTo(300);
        assertThat(redis.getExpire(generation, TimeUnit.SECONDS)).isPositive();
    }

    /**
     * Bu kopyanın belleği atılınca (L1) tablo değil paylaşılan kopya (L2) okunur: elle SQL ile yazılan satır görünmez.
     * Paylaşılan kopya da atılınca tablo okunur.
     */
    @Test
    void theLocalCopyIsReloadedFromTheSharedCopy() {
        assertUnauthenticatedDetail(FILE_MESSAGE_TR);
        insert("Elle SQL ile değişiklik.");

        store.invalidate();
        assertUnauthenticatedDetail(FILE_MESSAGE_TR);

        redis.delete(messages);
        store.invalidate();
        assertUnauthenticatedDetail("Elle SQL ile değişiklik.");
        assertThat(redis.<String, String>opsForHash().entries(messages))
                .containsEntry(AUTHENTICATION_REQUIRED + "|tr", "Elle SQL ile değişiklik.");
    }

    /** Yönetici API'siyle değişiklik: sayaç artar, paylaşılan kopya silinir, kanala duyurulur. */
    @Test
    void aChangeIsAnnounced() throws InterruptedException {
        assertUnauthenticatedDetail(FILE_MESSAGE_TR);
        long before = Long.parseLong(
                Optional.ofNullable(redis.opsForValue().get(generation)).orElse("0"));
        CountDownLatch announced = new CountDownLatch(1);
        MessageListener listener = (message, pattern) -> announced.countDown();
        listeners.addMessageListener(listener, new ChannelTopic(RedisErrorMessageSnapshot.channel(namespace)));
        try {
            client.put()
                    .uri(API + "/{code}/{locale}", AUTHENTICATION_REQUIRED, "tr")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("message", "Önce giriş yapın."))
                    .headers(headers -> headers.setBearerAuth(ada))
                    .exchange()
                    .expectStatus()
                    .isOk();

            assertThat(announced.await(DEADLINE.toSeconds(), TimeUnit.SECONDS)).isTrue();
        } finally {
            listeners.removeMessageListener(listener);
        }
        assertThat(redis.opsForValue().get(generation)).isEqualTo(String.valueOf(before + 1));
        assertThat(redis.hasKey(messages)).isFalse();
        assertUnauthenticatedDetail("Önce giriş yapın.");
    }

    /** Başka bir servis kopyası tabloyu değiştirip duyurdu: bu kopya yenileme süresini (5 dakika) beklemeden görür. */
    @Test
    void anotherInstancesChangeIsSeenAtOnce() {
        assertUnauthenticatedDetail(FILE_MESSAGE_TR);

        insert("Başka bir kopyadan değişiklik.");
        anotherInstance(new JdbcErrorMessageStore(jdbc)).changed();

        long deadline = System.nanoTime() + DEADLINE.toNanos();
        while (store.find(AUTHENTICATION_REQUIRED, "tr").isEmpty() && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertUnauthenticatedDetail("Başka bir kopyadan değişiklik.");
    }

    /**
     * Yarış: bir kopya tabloyu okudu ama Redis'e henüz yazmadı; bu arada başka bir kopya değişiklik yaptı. Okuyanın eski
     * satırları Redis'e yazılmaz (sayaç değişti), yoksa eski kopya süresi dolana kadar herkese dağıtılırdı.
     */
    @Test
    void aLoadThatRacedAChangeDoesNotStoreTheOldCopy() throws Exception {
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ErrorMessageStore slowTable = new SlowTable(new JdbcErrorMessageStore(jdbc), read, release);
        CompletableFuture<Map<MessageKey, String>> loading =
                CompletableFuture.supplyAsync(() -> anotherInstance(slowTable).load());
        assertThat(read.await(DEADLINE.toSeconds(), TimeUnit.SECONDS)).isTrue();

        insert("Yarışta yazılan değişiklik.");
        store.changed();
        release.countDown();

        assertThat(loading.get(DEADLINE.toSeconds(), TimeUnit.SECONDS)).isEmpty();
        assertThat(redis.hasKey(messages)).isFalse();
        assertUnauthenticatedDetail("Yarışta yazılan değişiklik.");
    }

    private ErrorMessageSnapshot anotherInstance(ErrorMessageStore table) {
        return new RedisErrorMessageSnapshot(table, redis, namespace, Duration.ofMinutes(5));
    }

    private void insert(String message) {
        jdbc.sql("insert into error_message (code, locale, message, updated_by) values (?, ?, ?, gen_random_uuid())")
                .params(AUTHENTICATION_REQUIRED, "tr", message)
                .update();
    }

    private void assertUnauthenticatedDetail(String detail) {
        client.get()
                .uri(API)
                .header(HttpHeaders.ACCEPT_LANGUAGE, "tr")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(detail);
    }

    /** Tabloyu okur, sonra test izin verene kadar bekler: okuma ile Redis'e yazma arasındaki an. */
    private record SlowTable(ErrorMessageStore table, CountDownLatch read, CountDownLatch release)
            implements ErrorMessageStore {

        @Override
        public List<ErrorMessageOverride> findAll() {
            List<ErrorMessageOverride> rows = table.findAll();
            read.countDown();
            try {
                assertThat(release.await(DEADLINE.toSeconds(), TimeUnit.SECONDS))
                        .isTrue();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            }
            return rows;
        }

        @Override
        public Optional<String> find(String code, String locale) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(String code, String locale) {
            throw new UnsupportedOperationException();
        }
    }
}
