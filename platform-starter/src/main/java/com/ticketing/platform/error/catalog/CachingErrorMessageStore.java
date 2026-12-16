package com.ticketing.platform.error.catalog;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.Collectors;

/**
 * Hata kataloğunun önbelleği, servis belleğinde (ADR-0027). {@code error_message} tablosunun tamamı tek bir kopyada
 * tutulur: tablo yalnızca değişiklikleri tuttuğu için küçüktür, bir hata yanıtı tabloya gitmez. Değişikliği olmayan
 * kod ("yok" cevabı) da kopyada yanıtlanır; hata yanıtlarının çoğu böyledir.
 *
 * <p><b>Tazelik.</b> Kopya {@code refresh} süresinden eskiyse okunduğunda arka planda yeniden yüklenir
 * ({@code refreshAfterWrite}); yükleme sürerken eski kopya döner, hata yanıtı veritabanını beklemez. Yükleme başarısız
 * olursa (veritabanı kapalı) eski kopya kalır. Bu servis kopyasındaki bir değişiklik ({@link #save}, {@link #delete})
 * kopyayı hemen atar. Başka bir kopyanın ya da elle SQL'in değişikliği en geç bir sonraki yenilemede görünür.
 *
 * <p>İlk yükleme beklenir: kopya yokken veritabanı kapalıysa {@link org.springframework.dao.DataAccessException}
 * çağırana gider ve {@link DatabaseErrorCatalog} dosyaya düşer.
 */
public final class CachingErrorMessageStore implements ErrorMessageStore {

    /** Ölçümlerdeki adı ({@code cache.gets{cache="error-messages"}}). */
    public static final String CACHE_NAME = "error-messages";

    private static final String ALL = "all";

    private final ErrorMessageStore database;
    private final LoadingCache<String, Map<Key, String>> cache;

    public CachingErrorMessageStore(ErrorMessageStore database, Duration refresh) {
        this(database, refresh, Ticker.systemTicker(), ForkJoinPool.commonPool());
    }

    /** Testler için: saat ({@code ticker}) ve yenilemeyi çalıştıran {@code executor} testin elinde. */
    CachingErrorMessageStore(ErrorMessageStore database, Duration refresh, Ticker ticker, Executor executor) {
        this.database = database;
        this.cache = Caffeine.newBuilder()
                .refreshAfterWrite(refresh)
                .ticker(ticker)
                .executor(executor)
                .recordStats()
                .build(key -> load());
    }

    /** Ölçümler için (Micrometer {@code CaffeineCacheMetrics}). */
    public Cache<?, ?> cache() {
        return cache;
    }

    @Override
    public Optional<String> find(String code, String locale) {
        return Optional.ofNullable(cache.get(ALL).get(new Key(code, locale)));
    }

    /** Yönetici listesi önbellekten değil tablodan: kim, ne zaman değiştirdi. */
    @Override
    public List<ErrorMessageOverride> findAll() {
        return database.findAll();
    }

    @Override
    public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
        ErrorMessageOverride saved = database.save(code, locale, message, updatedBy);
        invalidate();
        return saved;
    }

    @Override
    public void delete(String code, String locale) {
        database.delete(code, locale);
        invalidate();
    }

    /**
     * Kopyayı atar; bir sonraki hata yanıtı tabloyu yeniden okur. Süren bir yenileme varsa sonucu kullanılmaz
     * (Caffeine 3). step-04'te başka servis kopyalarından gelen temizleme mesajı da bunu çağırır.
     */
    public void invalidate() {
        cache.invalidate(ALL);
    }

    private Map<Key, String> load() {
        return database.findAll().stream()
                .collect(Collectors.toUnmodifiableMap(
                        override -> new Key(override.code(), override.locale()), ErrorMessageOverride::message));
    }

    private record Key(String code, String locale) {}
}
