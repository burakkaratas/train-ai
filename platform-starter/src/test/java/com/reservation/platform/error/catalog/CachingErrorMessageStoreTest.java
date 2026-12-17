package com.reservation.platform.error.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * Kataloğun önbelleği (ADR-0027): tablo bir kez okunur, "yok" cevabı da önbellekte; kopya süresi dolunca arka planda
 * yenilenir, veritabanı kapalıysa eski kopya kalır. Saat ({@code ticker}) testin elinde; yenileme aynı thread'de
 * çalışır ({@code executor}), böylece sonucu hemen görülür. Gerçek tabloyla: servislerin {@code ErrorMessageOverrideIT}.
 */
class CachingErrorMessageStoreTest {

    private static final Duration REFRESH = Duration.ofSeconds(30);
    private static final UUID ADA = UUID.fromString("0193f000-0000-7000-8000-00000000000a");

    private final FakeDatabase database = new FakeDatabase();
    private final AtomicLong nanos = new AtomicLong();
    private final CachingErrorMessageStore store = new CachingErrorMessageStore(
            database, ErrorMessageSnapshot.of(database), REFRESH, nanos::get, Runnable::run);

    @Test
    void theTableIsReadOnceForAllCodes() {
        database.rows.add(row("PLT-SEC-0001", "tr", "Giriş yapın."));

        assertThat(store.find("PLT-SEC-0001", "tr")).contains("Giriş yapın.");
        assertThat(store.find("PLT-SEC-0001", "en")).isEmpty();
        assertThat(store.find("INV-BUS-0001", "tr")).isEmpty();
        assertThat(database.loads).isEqualTo(1);
    }

    /** Bu servis kopyasındaki değişiklik hemen görünür. */
    @Test
    void aChangeHereIsSeenAtOnce() {
        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();

        store.save("PLT-SEC-0001", "tr", "Giriş yapın.", ADA);
        assertThat(store.find("PLT-SEC-0001", "tr")).contains("Giriş yapın.");

        store.delete("PLT-SEC-0001", "tr");
        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();
    }

    /**
     * Değişiklik paylaşılan kopyaya duyurulur (ADR-0030); başka kopyanın duyurusu ({@code invalidate}) ise yalnızca bu
     * belleği atar, duyuruyu geri yansıtmaz.
     */
    @Test
    void aChangeIsAnnouncedButAnAnnouncementIsNotEchoed() {
        AtomicLong announced = new AtomicLong();
        ErrorMessageSnapshot shared = new ErrorMessageSnapshot() {
            @Override
            public Map<MessageKey, String> load() {
                return ErrorMessageSnapshot.messagesOf(database);
            }

            @Override
            public void changed() {
                announced.incrementAndGet();
            }
        };
        CachingErrorMessageStore announcing =
                new CachingErrorMessageStore(database, shared, REFRESH, nanos::get, Runnable::run);

        announcing.save("PLT-SEC-0001", "tr", "Giriş yapın.", ADA);
        announcing.delete("PLT-SEC-0001", "tr");
        assertThat(announced).hasValue(2);

        assertThat(announcing.find("PLT-SEC-0001", "tr")).isEmpty();
        database.rows.add(row("PLT-SEC-0001", "tr", "Giriş yapın."));
        announcing.invalidate();
        assertThat(announcing.find("PLT-SEC-0001", "tr")).contains("Giriş yapın.");
        assertThat(announced).hasValue(2);
    }

    /** Yönetici listesi önbellekten değil tablodan: kopya eskiyken de son satırları, kimin değiştirdiğiyle gösterir. */
    @Test
    void theAdministratorListReadsTheTable() {
        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();
        database.rows.add(row("PLT-SEC-0001", "tr", "Giriş yapın."));

        assertThat(store.findAll()).extracting(ErrorMessageOverride::message).containsExactly("Giriş yapın.");
        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();
    }

    /** Başka bir servis kopyasının (ya da elle SQL'in) değişikliği: süre dolana kadar eski kopya, sonra yenisi. */
    @Test
    void aChangeElsewhereIsSeenAfterTheRefresh() {
        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();
        database.rows.add(row("PLT-SEC-0001", "tr", "Giriş yapın."));

        // Tam 30 saniye: henüz eski sayılmaz, süreden eski olan yenilenir.
        advance(REFRESH);
        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();

        advance(Duration.ofSeconds(1));
        store.find("PLT-SEC-0001", "tr");
        assertThat(store.find("PLT-SEC-0001", "tr")).contains("Giriş yapın.");
        assertThat(database.loads).isEqualTo(2);
    }

    /**
     * Yenileme başarısız: hata yanıtı veritabanını beklemez, son kopya kalır. Kopya hâlâ eski sayılır, bir sonraki
     * okuma yeniden dener (aynı anda tek yenileme).
     */
    @Test
    void aFailedRefreshKeepsTheLastCopy() {
        database.rows.add(row("PLT-SEC-0001", "tr", "Giriş yapın."));
        assertThat(store.find("PLT-SEC-0001", "tr")).contains("Giriş yapın.");

        database.down = true;
        advance(REFRESH.multipliedBy(10));
        assertThat(store.find("PLT-SEC-0001", "tr")).contains("Giriş yapın.");
        assertThat(store.find("PLT-SEC-0001", "tr")).contains("Giriş yapın.");

        database.down = false;
        database.rows.clear();
        store.find("PLT-SEC-0001", "tr");
        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();
    }

    /**
     * Yarış: yenileme tabloyu okudu ama henüz bitmedi; bu arada yönetici mesajı değiştirdi. Biten yenilemenin eski kopyası
     * kullanılmaz (Caffeine 3), değişiklik kaybolmaz. Yenileme gerçekten başka bir thread'de.
     */
    @Test
    void aRefreshStartedBeforeAChangeDoesNotBringBackTheOldCopy() throws InterruptedException {
        ExecutorService refresher = Executors.newSingleThreadExecutor();
        CachingErrorMessageStore racing = new CachingErrorMessageStore(
                database, ErrorMessageSnapshot.of(database), REFRESH, nanos::get, refresher);
        assertThat(racing.find("PLT-SEC-0001", "tr")).isEmpty();

        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        database.afterRead = () -> {
            read.countDown();
            await(release);
        };
        advance(REFRESH.plusSeconds(1));
        assertThat(racing.find("PLT-SEC-0001", "tr")).isEmpty();
        assertThat(read.await(10, TimeUnit.SECONDS)).isTrue();

        database.afterRead = () -> {};
        racing.save("PLT-SEC-0001", "tr", "Giriş yapın.", ADA);
        release.countDown();
        refresher.shutdown();
        assertThat(refresher.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        assertThat(racing.find("PLT-SEC-0001", "tr")).contains("Giriş yapın.");
    }

    /** Kopya yokken veritabanı kapalı: hata çağırana gider, katalog dosyaya düşer ({@code DatabaseErrorCatalogTest}). */
    @Test
    void withoutACopyTheFailureReachesTheCaller() {
        database.down = true;

        assertThatExceptionOfType(DataAccessResourceFailureException.class)
                .isThrownBy(() -> store.find("PLT-SEC-0001", "tr"));
    }

    @Test
    void lookupsAreMeasured() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CaffeineCacheMetrics.monitor(registry, store.cache(), CachingErrorMessageStore.CACHE_NAME);

        store.find("PLT-SEC-0001", "tr");
        store.find("PLT-SEC-0002", "tr");
        store.find("PLT-SEC-0003", "en");

        assertThat(gets(registry, "miss")).isEqualTo(1);
        assertThat(gets(registry, "hit")).isEqualTo(2);
    }

    private static double gets(SimpleMeterRegistry registry, String result) {
        FunctionCounter counter = registry.get("cache.gets")
                .tag("cache", CachingErrorMessageStore.CACHE_NAME)
                .tag("result", result)
                .functionCounter();
        return counter.count();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        }
    }

    private void advance(Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }

    private static ErrorMessageOverride row(String code, String locale, String message) {
        return new ErrorMessageOverride(code, locale, message, Instant.EPOCH, ADA);
    }

    private static final class FakeDatabase implements ErrorMessageStore {

        private final List<ErrorMessageOverride> rows = new ArrayList<>();
        private int loads;
        private volatile boolean down;
        private volatile Runnable afterRead = () -> {};

        @Override
        public Optional<String> find(String code, String locale) {
            throw new UnsupportedOperationException("the cache reads the whole table");
        }

        @Override
        public List<ErrorMessageOverride> findAll() {
            if (down) {
                throw new DataAccessResourceFailureException("Connection refused");
            }
            loads++;
            List<ErrorMessageOverride> copy = List.copyOf(rows);
            afterRead.run();
            return copy;
        }

        @Override
        public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
            delete(code, locale);
            ErrorMessageOverride saved = row(code, locale, message);
            rows.add(saved);
            return saved;
        }

        @Override
        public void delete(String code, String locale) {
            rows.removeIf(row -> row.code().equals(code) && row.locale().equals(locale));
        }
    }
}
