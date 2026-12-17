package com.reservation.platform.error.catalog;

import com.reservation.platform.redis.RedisNamespace;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Tablonun servis kopyaları arasında paylaşılan kopyası, Redis'te (L2, ADR-0030). Servis belleğindeki önbellek (L1)
 * yenilenirken önce buraya bakar; yoksa tabloyu okur ve buraya yazar. Aynı servisin dört kopyası tabloyu süre başına
 * bir kez okur, dört kez değil.
 *
 * <pre>
 * inventory:errors:messages     hash: "PLT-SEC-0001|tr" → mesaj; "#" → yüklendi işareti (boş tablo da kopyadır)
 * inventory:errors:generation   sayaç: her değişiklik bir artırır
 * inventory:errors:changed      kanal: "tablo değişti", her kopya L1'ini atar
 * </pre>
 *
 * <p><b>Yarış.</b> Bir kopya tabloyu okurken başka bir kopya değişiklik yaparsa, okuyan eski satırları Redis'e geri
 * yazabilirdi; eski kopya süresi dolana kadar herkese dağıtılırdı (cache-aside'ın bilinen yarışı). Bu yüzden yazma
 * koşullu: tabloyu okumadan önce sayaca bakılır, Redis'e yazarken sayaç hâlâ aynıysa yazılır. Denetim ve yazma tek bir
 * Lua betiğinde, araya başka komut giremez.
 *
 * <p><b>Redis kapalıysa</b> tablo okunur: hata yanıtı Redis'e bağlı değildir. Değişiklik duyurulamazsa öbür kopyalar
 * onu L1'in yenilemesinde görür. İki durumda da uyarı loglanır.
 */
public final class RedisErrorMessageSnapshot implements ErrorMessageSnapshot {

    private static final Logger LOG = LoggerFactory.getLogger(RedisErrorMessageSnapshot.class);

    /** Hash'te her zaman bulunan alan: değişikliği olmayan tablo da bir kopyadır, Redis'te boş hash olmaz. */
    static final String LOADED = "#";

    private static final String SEPARATOR = "|";

    /**
     * Sayacın süresi. Her anahtarın bir süresi olmalı (ADR-0029, {@code noeviction}). Sayaç kaybolursa koşullu
     * yazmalar reddedilir, bir sonraki yükleme yeniden yazar; kopya eskimez.
     */
    static final Duration GENERATION_TTL = Duration.ofDays(1);

    /** KEYS: kopya, sayaç. ARGV: okumadan önceki sayaç, süre (ms), alan, değer, alan, değer, ... */
    private static final RedisScript<Long> STORE_IF_UNCHANGED = RedisScript.of("""
            if (redis.call('GET', KEYS[2]) or '0') ~= ARGV[1] then
              return 0
            end
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], unpack(ARGV, 3))
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return 1
            """, Long.class);

    /** KEYS: kopya, sayaç. ARGV: sayacın süresi (ms), kanal. */
    private static final RedisScript<Long> CHANGED = RedisScript.of("""
            redis.call('INCR', KEYS[2])
            redis.call('PEXPIRE', KEYS[2], ARGV[1])
            redis.call('DEL', KEYS[1])
            return redis.call('PUBLISH', ARGV[2], 'changed')
            """, Long.class);

    private final ErrorMessageStore table;
    private final StringRedisTemplate redis;
    private final Duration ttl;
    private final String messages;
    private final String generation;
    private final String channel;

    /**
     * @param table kopyanın kaynağı
     * @param ttl Redis'teki kopyanın süresi; elle SQL ile yapılan değişiklik en geç bu süre (ve L1'in yenilemesi) sonra
     *     görünür
     */
    public RedisErrorMessageSnapshot(
            ErrorMessageStore table, StringRedisTemplate redis, RedisNamespace namespace, Duration ttl) {
        this.table = table;
        this.redis = redis;
        this.ttl = ttl;
        this.messages = namespace.key("errors", "messages");
        this.generation = namespace.key("errors", "generation");
        this.channel = channel(namespace);
    }

    /** Değişiklik duyurularının kanalı: {@code inventory:errors:changed}. */
    public static String channel(RedisNamespace namespace) {
        return namespace.channel("errors", "changed");
    }

    @Override
    public Map<MessageKey, String> load() {
        String seen;
        try {
            Map<String, String> shared = redis.<String, String>opsForHash().entries(messages);
            if (!shared.isEmpty()) {
                return decode(shared);
            }
            seen = Objects.requireNonNullElse(redis.opsForValue().get(generation), "0");
        } catch (DataAccessException redisDown) {
            LOG.warn("Shared error message copy unavailable, reading the table: {}", redisDown.getMessage());
            return ErrorMessageSnapshot.messagesOf(table);
        }
        Map<MessageKey, String> fromTable = ErrorMessageSnapshot.messagesOf(table);
        store(seen, fromTable);
        return fromTable;
    }

    @Override
    public void changed() {
        try {
            redis.execute(CHANGED, List.of(messages, generation), String.valueOf(GENERATION_TTL.toMillis()), channel);
        } catch (DataAccessException redisDown) {
            LOG.warn(
                    "Error message change not announced, other instances see it after their refresh: {}",
                    redisDown.getMessage());
        }
    }

    private void store(String seen, Map<MessageKey, String> fromTable) {
        List<String> arguments = new ArrayList<>();
        arguments.add(seen);
        arguments.add(String.valueOf(ttl.toMillis()));
        arguments.add(LOADED);
        arguments.add("1");
        fromTable.forEach((key, message) -> {
            arguments.add(key.code() + SEPARATOR + key.locale());
            arguments.add(message);
        });
        try {
            redis.execute(STORE_IF_UNCHANGED, List.of(messages, generation), arguments.toArray());
        } catch (DataAccessException redisDown) {
            LOG.warn("Shared error message copy not written: {}", redisDown.getMessage());
        }
    }

    private static Map<MessageKey, String> decode(Map<String, String> shared) {
        Map<MessageKey, String> decoded = new HashMap<>();
        shared.forEach((field, message) -> {
            int separator = field.indexOf(SEPARATOR);
            if (separator > 0) {
                decoded.put(new MessageKey(field.substring(0, separator), field.substring(separator + 1)), message);
            }
        });
        return Map.copyOf(decoded);
    }
}
