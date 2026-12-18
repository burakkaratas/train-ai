package com.reservation.inventory.adapter.out.redis;

import java.util.ArrayList;
import java.util.List;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Bir kalıba uyan anahtarları siler: {@code SCAN} ile sayfa sayfa bulur, {@code UNLINK} ile siler. {@code KEYS} değil:
 * o, Redis'i bütün anahtarları dolaşana kadar durdurur. {@code UNLINK}, belleği arka planda geri verir.
 *
 * <p>Atomik değil: tarama sürerken yazılan anahtar silinmeyebilir. İptal temizliği (ADR-0043) için yeterli: iptal
 * edilen etkinliğe yeni tutma yazılmaz, kaçan tutmanın süresi dolar.
 */
final class RedisKeyScan {

    private static final int BATCH = 500;

    private RedisKeyScan() {}

    /** Kalıba uyan anahtarları siler; silinen sayı. Redis'e ulaşılamazsa {@code DataAccessException} çağırana gider. */
    static long unlinkMatching(StringRedisTemplate redis, String pattern) {
        long removed = 0;
        List<String> batch = new ArrayList<>(BATCH);
        try (Cursor<String> keys =
                redis.scan(ScanOptions.scanOptions().match(pattern).count(BATCH).build())) {
            while (keys.hasNext()) {
                batch.add(keys.next());
                if (batch.size() == BATCH) {
                    removed += unlink(redis, batch);
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) {
            removed += unlink(redis, batch);
        }
        return removed;
    }

    private static long unlink(StringRedisTemplate redis, List<String> keys) {
        Long removed = redis.unlink(keys);
        return removed == null ? 0 : removed;
    }
}
