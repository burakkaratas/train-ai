package com.reservation.inventory.adapter.out.redis;

import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.platform.redis.RedisNamespace;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Slot tutmaları Redis'te (ADR-0032).
 *
 * <pre>
 * inventory:hold:{etkinlik}:slot:{slot}   string: tutmanın kimliği; PX = tutmanın süresi
 * inventory:hold:{etkinlik}:{tutma}         hash: holder, expiresAt, slots; aynı süre
 * </pre>
 *
 * <p><b>Neden tek slot için {@code SET NX PX} yetmiyor?</b> {@code SET key value NX PX 600000} tek komutta "yoksa
 * yaz, 10 dakika sonra sil" der; iki istek aynı anda gelirse yalnızca biri yazar. Ama dört slot dört komut olurdu:
 * üçüncüde başkasına takılan istek ilk ikisini geri almak zorunda kalırdı, o arada o ikisini isteyen de geri çevrilirdi.
 * Lua betiği hepsini bir adımda yapar: önce dört anahtara bakar, biri varsa hiçbirini yazmaz. Redis betiği bölmeden
 * çalıştırır; araya başka komut girmez.
 *
 * <p><b>Süslü parantez ({@code {etkinlik}}) bir hash tag'dir.</b> Redis Cluster anahtarın yuvasını (slot) yalnızca
 * parantez içinden hesaplar: bir etkinliğin bütün anahtarları aynı yuvada, aynı düğümde olur. Çok anahtarlı betik ve
 * {@code MGET} Cluster'da yalnızca böyle çalışır (step-04.1'de tek düğüm; ileride Cluster'a geçilirse anahtar değişmez).
 *
 * <p>Bırakma koşulludur: slotun anahtarı hâlâ bu tutmanın kimliğini taşıyorsa silinir. Süresi dolup başkasınca
 * tutulmuş bir slotu eski tutmanın sahibi bırakamaz.
 */
@Component
class RedisSlotHoldStore implements SlotHoldStore {

    private static final Logger LOG = LoggerFactory.getLogger(RedisSlotHoldStore.class);

    /**
     * KEYS: tutma, slot, slot, ... ARGV: tutmanın kimliği, süre (ms), tutan, bitiş (ms), slotlar. Tutulmuş
     * slotların sırasını (1'den, virgülle) döner; boşsa hepsi tutuldu.
     */
    private static final RedisScript<String> HOLD = RedisScript.of("""
            local taken = {}
            for i = 2, #KEYS do
              if redis.call('EXISTS', KEYS[i]) == 1 then
                taken[#taken + 1] = tostring(i - 1)
              end
            end
            if #taken > 0 then
              return table.concat(taken, ',')
            end
            for i = 2, #KEYS do
              redis.call('SET', KEYS[i], ARGV[1], 'PX', ARGV[2])
            end
            redis.call('HSET', KEYS[1], 'holder', ARGV[3], 'expiresAt', ARGV[4], 'slots', ARGV[5])
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return ''
            """, String.class);

    /** KEYS: tutma, slot, slot, ... ARGV: tutmanın kimliği. */
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            for i = 2, #KEYS do
              if redis.call('GET', KEYS[i]) == ARGV[1] then
                redis.call('DEL', KEYS[i])
              end
            end
            return redis.call('DEL', KEYS[1])
            """, Long.class);

    private static final String HOLDER = "holder";
    private static final String EXPIRES_AT = "expiresAt";
    private static final String SLOTS = "slots";
    private static final String SEPARATOR = ",";
    private static final Pattern COMMA = Pattern.compile(SEPARATOR);

    private final StringRedisTemplate redis;
    private final RedisNamespace namespace;
    private final Clock clock;

    RedisSlotHoldStore(StringRedisTemplate redis, RedisNamespace namespace, Clock clock) {
        this.redis = redis;
        this.namespace = namespace;
        this.clock = clock;
    }

    @Override
    public HoldAttempt hold(SlotHold hold) {
        List<String> keys = new ArrayList<>();
        keys.add(holdKey(hold.eventId(), hold.id()));
        hold.slots().forEach(slot -> keys.add(slotKey(hold.eventId(), slot)));
        // Süre bitişten hesaplanır, uygulamanın saatiyle: Redis'in PX'i ile tablodaki held_until aynı anı gösterir.
        long ttl =
                Math.max(1, Duration.between(clock.instant(), hold.expiresAt()).toMillis());
        String taken;
        try {
            taken = redis.execute(
                    HOLD,
                    keys,
                    hold.id().toString(),
                    String.valueOf(ttl),
                    hold.holderId().toString(),
                    String.valueOf(hold.expiresAt().toEpochMilli()),
                    hold.slots().stream().map(SlotId::toString).collect(Collectors.joining(SEPARATOR)));
        } catch (DataAccessException redisDown) {
            LOG.warn("Slot hold not written to Redis: {}", redisDown.getMessage());
            return new Unavailable();
        }
        if (taken == null || taken.isEmpty()) {
            return new Held();
        }
        Set<SlotId> slots = new HashSet<>();
        COMMA.splitAsStream(taken).forEach(position -> slots.add(hold.slots().get(Integer.parseInt(position) - 1)));
        return new Taken(slots);
    }

    @Override
    public Lookup find(EventId event, HoldId id) {
        Map<String, String> fields;
        try {
            fields = redis.<String, String>opsForHash().entries(holdKey(event, id));
        } catch (DataAccessException redisDown) {
            LOG.warn("Slot hold not read from Redis: {}", redisDown.getMessage());
            return new Unavailable();
        }
        if (fields.isEmpty()) {
            return new Missing();
        }
        List<SlotId> slots = COMMA.splitAsStream(required(fields, SLOTS))
                .map(slot -> new SlotId(UUID.fromString(slot)))
                .toList();
        return new Found(new SlotHold(
                id,
                event,
                UUID.fromString(required(fields, HOLDER)),
                slots,
                Instant.ofEpochMilli(Long.parseLong(required(fields, EXPIRES_AT)))));
    }

    @Override
    public void release(SlotHold hold) {
        List<String> keys = new ArrayList<>();
        keys.add(holdKey(hold.eventId(), hold.id()));
        hold.slots().forEach(slot -> keys.add(slotKey(hold.eventId(), slot)));
        try {
            redis.execute(RELEASE, keys, hold.id().toString());
        } catch (DataAccessException redisDown) {
            LOG.warn("Slot hold not released, it expires at {}: {}", hold.expiresAt(), redisDown.getMessage());
        }
    }

    /**
     * İki kalıp: slotların işaretleri ({@code hold:{etkinlik}:slot:*}) ve tutmaların kendisi
     * ({@code hold:{etkinlik}:<tutma>}). Tutmanın kimliği bir UUID, onaltılık bir rakamla başlar; adet tutmalarının
     * anahtarları ({@code hold:{etkinlik}:pool:...}) bu kalıba girmez, onları kendi deposu siler.
     */
    @Override
    public void releaseAll(EventId event) {
        try {
            long removed = RedisKeyScan.unlinkMatching(redis, namespace.key("hold", tag(event), "slot", "*"))
                    + RedisKeyScan.unlinkMatching(redis, namespace.key("hold", tag(event), "[0-9a-f]*"));
            LOG.info("Released {} slot hold keys of cancelled event {}", removed, event.value());
        } catch (DataAccessException redisDown) {
            LOG.warn(
                    "Slot holds of event {} not released, they expire on their own: {}",
                    event.value(),
                    redisDown.getMessage());
        }
    }

    @Override
    public Optional<Set<SlotId>> heldAmong(EventId event, Collection<SlotId> slots) {
        List<SlotId> asked = List.copyOf(slots);
        List<@Nullable String> values;
        try {
            values = redis.opsForValue()
                    .multiGet(asked.stream().map(slot -> slotKey(event, slot)).toList());
        } catch (DataAccessException redisDown) {
            LOG.warn("Slot holds not read from Redis: {}", redisDown.getMessage());
            return Optional.empty();
        }
        if (values == null) {
            return Optional.empty();
        }
        Set<SlotId> held = new HashSet<>();
        for (int i = 0; i < asked.size(); i++) {
            if (values.get(i) != null) {
                held.add(asked.get(i));
            }
        }
        return Optional.of(held);
    }

    private String slotKey(EventId event, SlotId slot) {
        return namespace.key("hold", tag(event), "slot", slot.toString());
    }

    private String holdKey(EventId event, HoldId id) {
        return namespace.key("hold", tag(event), id.toString());
    }

    private static String required(Map<String, String> fields, String name) {
        return Objects.requireNonNull(fields.get(name), name);
    }

    private static String tag(EventId event) {
        return "{" + event.value() + "}";
    }
}
