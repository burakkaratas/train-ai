package com.reservation.platform.error.catalog;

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

/**
 * Hata kataloğunun önbelleği, servis belleğinde (L1, ADR-0027). {@code error_message} tablosunun tamamı tek bir kopyada
 * tutulur: tablo yalnızca değişiklikleri tuttuğu için küçüktür, bir hata yanıtı tabloya gitmez. Değişikliği olmayan
 * kod ("yok" cevabı) da kopyada yanıtlanır; hata yanıtlarının çoğu böyledir.
 *
 * <p>Kopya {@link ErrorMessageSnapshot}'tan yüklenir: Redis varsa servis kopyaları arasında paylaşılan kopyadan (L2,
 * ADR-0030), yoksa tablodan.
 *
 * <p><b>Tazelik.</b> Kopya {@code refresh} süresinden eskiyse okunduğunda arka planda yeniden yüklenir
 * ({@code refreshAfterWrite}); yükleme sürerken eski kopya döner, hata yanıtı veritabanını beklemez. Yükleme başarısız
 * olursa (veritabanı kapalı) eski kopya kalır. Bir değişiklik ({@link #save}, {@link #delete}) bu kopyayı hemen atar
 * ve duyurulur ({@link ErrorMessageSnapshot#changed}); aynı servisin öbür kopyaları duyuruyu alınca
 * {@link #invalidate} çağırır. Duyuruyu kaçıran kopya ya da elle SQL'in değişikliği en geç bir sonraki yenilemede
 * görünür.
 *
 * <p>İlk yükleme beklenir: kopya yokken veritabanı kapalıysa {@link org.springframework.dao.DataAccessException}
 * çağırana gider ve {@link DatabaseErrorCatalog} dosyaya düşer.
 */
public final class CachingErrorMessageStore implements ErrorMessageStore {

    /** Ölçümlerdeki adı ({@code cache.gets{cache="error-messages"}}). */
    public static final String CACHE_NAME = "error-messages";

    private static final String ALL = "all";

    private final ErrorMessageStore database;
    private final ErrorMessageSnapshot snapshot;
    private final LoadingCache<String, Map<MessageKey, String>> cache;

    public CachingErrorMessageStore(ErrorMessageStore database, ErrorMessageSnapshot snapshot, Duration refresh) {
        this(database, snapshot, refresh, Ticker.systemTicker(), ForkJoinPool.commonPool());
    }

    /** Testler için: saat ({@code ticker}) ve yenilemeyi çalıştıran {@code executor} testin elinde. */
    CachingErrorMessageStore(
            ErrorMessageStore database,
            ErrorMessageSnapshot snapshot,
            Duration refresh,
            Ticker ticker,
            Executor executor) {
        this.database = database;
        this.snapshot = snapshot;
        this.cache = Caffeine.newBuilder()
                .refreshAfterWrite(refresh)
                .ticker(ticker)
                .executor(executor)
                .recordStats()
                .build(key -> snapshot.load());
    }

    /** Ölçümler için: {@code cache().stats()} isabet ve kaçırmayı verir ({@code recordStats} açık). */
    public Cache<?, ?> cache() {
        return cache;
    }

    @Override
    public Optional<String> find(String code, String locale) {
        return Optional.ofNullable(cache.get(ALL).get(new MessageKey(code, locale)));
    }

    /** Yönetici listesi önbellekten değil tablodan: kim, ne zaman değiştirdi. */
    @Override
    public List<ErrorMessageOverride> findAll() {
        return database.findAll();
    }

    @Override
    public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
        ErrorMessageOverride saved = database.save(code, locale, message, updatedBy);
        changed();
        return saved;
    }

    @Override
    public void delete(String code, String locale) {
        database.delete(code, locale);
        changed();
    }

    /**
     * Tablo değişti: paylaşılan kopyayı at ve öbür kopyalara duyur, sonra bu kopyanın belleğindekini at. Elle SQL'den
     * sonra da çağrılabilir.
     */
    public void changed() {
        snapshot.changed();
        invalidate();
    }

    /**
     * Yalnızca bu kopyanın belleğindeki kopyayı atar; bir sonraki hata yanıtı yeniden yükler. Süren bir yenileme
     * varsa sonucu kullanılmaz (Caffeine 3). Başka bir kopyanın duyurusu (Redis pub/sub, ADR-0030) bunu çağırır.
     */
    public void invalidate() {
        cache.invalidate(ALL);
    }
}
