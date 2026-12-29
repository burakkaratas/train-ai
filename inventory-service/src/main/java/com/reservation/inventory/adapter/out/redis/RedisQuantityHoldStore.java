package com.reservation.inventory.adapter.out.redis;

import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.redis.RedisNamespace;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Adet tutmaları Redis'te (ADR-0040).
 *
 * <pre>
 * inventory:hold:{etkinlik}:pool:{bölüm}:holds          sorted set: üye "tutma:adet", skor = bitiş (ms)
 * inventory:hold:{etkinlik}:pool:{bölüm}:held           string: şu an tutulan toplam adet
 * inventory:hold:{etkinlik}:pool:{bölüm}:{tutma}        hash: holder, expiresAt, quantity; PX = tutmanın süresi
 * </pre>
 *
 * <p><b>Neden sayaç ve sıralı küme birlikte?</b> Kural "tutulanların toplamı + istenen ≤ sınır". Toplamı her istekte
 * bütün tutmaları gezerek hesaplamak, binlerce tutmalı bir havuzda her isteği yavaşlatırdı. Sayaç toplamı tutar; sıralı
 * küme bitiş sırasıyla süresi geçenleri bulur, betik onları sayaçtan düşer. Süre dolunca kimse silmese de yer geri
 * gelir: bir sonraki istek düşer.
 *
 * <p>Betik tek adımdır (Redis betiği bölmeden çalıştırır): temizlik, sayma ve yazma arasına başka istek girmez. 500 kişi
 * aynı 20 yere basarsa betik 500 kez sırayla çalışır, tam 20'si yer bulur.
 *
 * <p>Sıralı küme ve sayaç, eklenen her tutmayla tutmanın süresi kadar uzar ({@code PEXPIRE}, yalnızca uzatır): son
 * tutmanın süresi dolunca ikisi birlikte kalkar, havuz boşken anahtar kalmaz. Süslü parantez slotlardaki gibi bir hash
 * tag'dir: etkinliğin bütün anahtarları aynı Cluster yuvasında.
 */
@Component
class RedisQuantityHoldStore implements QuantityHoldStore {

    private static final Logger LOG = LoggerFactory.getLogger(RedisQuantityHoldStore.class);

    /** Ortak: süresi geçen tutmaları kümeden çıkar, adetlerini sayaçtan düş. KEYS[1] küme, KEYS[2] sayaç; ARGV[1] şimdi. */
    private static final String EXPIRE = """
            local expired = redis.call('ZRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
            if #expired > 0 then
              local freed = 0
              for _, member in ipairs(expired) do
                freed = freed + tonumber(string.match(member, ':(%d+)$'))
              end
              redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
              redis.call('DECRBY', KEYS[2], freed)
            end
            local held = tonumber(redis.call('GET', KEYS[2]) or '0')
            """;

    /**
     * KEYS: küme, sayaç, tutma. ARGV: şimdi (ms), üye, adet, sınır, süre (ms), bitiş (ms), tutan. Tutulduysa -1, yoksa
     * boş yer sayısı.
     */
    private static final RedisScript<Long> HOLD = RedisScript.of(EXPIRE + """
            local quantity = tonumber(ARGV[3])
            local limit = tonumber(ARGV[4])
            if held + quantity > limit then
              return math.max(0, limit - held)
            end
            redis.call('ZADD', KEYS[1], ARGV[6], ARGV[2])
            redis.call('INCRBY', KEYS[2], quantity)
            redis.call('HSET', KEYS[3], 'holder', ARGV[7], 'expiresAt', ARGV[6], 'quantity', ARGV[3], 'price', ARGV[8])
            for i = 1, 3 do
              if redis.call('PTTL', KEYS[i]) < tonumber(ARGV[5]) then
                redis.call('PEXPIRE', KEYS[i], ARGV[5])
              end
            end
            return -1
            """, Long.class);

    /** KEYS: küme, sayaç. ARGV: şimdi (ms). Tutulan toplam. */
    private static final RedisScript<Long> HELD = RedisScript.of(EXPIRE + "return held\n", Long.class);

    /**
     * KEYS: küme, sayaç, tutma. ARGV: üye, adet. Üye kümede yoksa (süresi dolup düşülmüş) sayaç ikinci kez düşülmez.
     */
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            redis.call('DEL', KEYS[3])
            if redis.call('ZREM', KEYS[1], ARGV[1]) == 1 then
              redis.call('DECRBY', KEYS[2], ARGV[2])
              return 1
            end
            return 0
            """, Long.class);

    private static final String HOLDER = "holder";
    private static final String EXPIRES_AT = "expiresAt";
    private static final String QUANTITY = "quantity";

    private final StringRedisTemplate redis;
    private final RedisNamespace namespace;
    private final Clock clock;

    RedisQuantityHoldStore(StringRedisTemplate redis, RedisNamespace namespace, Clock clock) {
        this.redis = redis;
        this.namespace = namespace;
        this.clock = clock;
    }

    @Override
    public HoldAttempt hold(QuantityHold hold, int limit) {
        long now = clock.millis();
        long ttl =
                Math.max(1, Duration.between(clock.instant(), hold.expiresAt()).toMillis());
        Long result;
        try {
            result = redis.execute(
                    HOLD,
                    List.of(
                            setKey(hold.eventId(), hold.section()),
                            counterKey(hold.eventId(), hold.section()),
                            holdKey(hold.eventId(), hold.section(), hold.id())),
                    String.valueOf(now),
                    member(hold),
                    String.valueOf(hold.quantity()),
                    String.valueOf(limit),
                    String.valueOf(ttl),
                    String.valueOf(hold.expiresAt().toEpochMilli()),
                    hold.holderId().toString(),
                    HoldPrice.write(hold.price()));
        } catch (DataAccessException redisDown) {
            LOG.warn("Quantity hold not written to Redis", redisDown);
            return new Unavailable();
        }
        long outcome = Objects.requireNonNull(result, "script result");
        // Pattern'lerde ilkel tipler (JEP 507, önizleme; ADR-0065): betik ya eksi bir sayı (tutuldu) ya da boş yer
        // sayısını döner. `case int available` yalnızca int'e kayıpsız sığan değere uyar; eski `(int) outcome`
        // daraltması taşan değeri sessizce keserdi. Son dal kalan her long: sayaç bozulmuş demektir.
        return switch (outcome) {
            case long held when held < 0 -> new Held();
            case int available -> new Full(available);
            case long corrupt -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null, corrupt);
        };
    }

    @Override
    public Lookup find(EventId event, SectionCode section, HoldId id) {
        Map<String, String> fields;
        try {
            fields = redis.<String, String>opsForHash().entries(holdKey(event, section, id));
        } catch (DataAccessException redisDown) {
            LOG.warn("Quantity hold not read from Redis", redisDown);
            return new Unavailable();
        }
        if (fields.isEmpty()) {
            return new Missing();
        }
        return new Found(new QuantityHold(
                id,
                event,
                section,
                UUID.fromString(required(fields, HOLDER)),
                Integer.parseInt(required(fields, QUANTITY)),
                Instant.ofEpochMilli(Long.parseLong(required(fields, EXPIRES_AT))),
                HoldPrice.read(fields)));
    }

    @Override
    public void release(QuantityHold hold) {
        try {
            redis.execute(
                    RELEASE,
                    List.of(
                            setKey(hold.eventId(), hold.section()),
                            counterKey(hold.eventId(), hold.section()),
                            holdKey(hold.eventId(), hold.section(), hold.id())),
                    member(hold),
                    String.valueOf(hold.quantity()));
        } catch (DataAccessException redisDown) {
            LOG.warn("Quantity hold not released, it expires at {}", hold.expiresAt(), redisDown);
        }
    }

    @Override
    public OptionalInt held(EventId event, SectionCode section) {
        Long held;
        try {
            held = redis.execute(
                    HELD, List.of(setKey(event, section), counterKey(event, section)), String.valueOf(clock.millis()));
        } catch (DataAccessException redisDown) {
            LOG.warn("Quantity holds not read from Redis", redisDown);
            return OptionalInt.empty();
        }
        return OptionalInt.of(Objects.requireNonNull(held, "script result").intValue());
    }

    /** Kümedeki üye: tutmanın kimliği ve adedi. Adet üyede, çünkü süresi geçeni düşerken başka anahtara bakılmaz. */
    private static String member(QuantityHold hold) {
        return hold.id() + ":" + hold.quantity();
    }

    /** Bütün bölümlerin tutmaları, sıralı kümeleri ve sayaçları: hepsi {@code hold:{etkinlik}:pool:} altında. */
    @Override
    public void releaseAll(EventId event) {
        try {
            long removed = RedisKeyScan.unlinkMatching(redis, namespace.key("hold", tag(event), "pool", "*"));
            LOG.info("Released {} quantity hold keys of cancelled event {}", removed, event.value());
        } catch (DataAccessException redisDown) {
            LOG.warn("Quantity holds of event {} not released, they expire on their own", event.value(), redisDown);
        }
    }

    private String setKey(EventId event, SectionCode section) {
        return namespace.key("hold", tag(event), "pool", section.value(), "holds");
    }

    private String counterKey(EventId event, SectionCode section) {
        return namespace.key("hold", tag(event), "pool", section.value(), "held");
    }

    private String holdKey(EventId event, SectionCode section, HoldId id) {
        return namespace.key("hold", tag(event), "pool", section.value(), id.toString());
    }

    private static String required(Map<String, String> fields, String name) {
        return Objects.requireNonNull(fields.get(name), name);
    }

    private static String tag(EventId event) {
        return "{" + event.value() + "}";
    }
}
