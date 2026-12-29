package com.reservation.inventory.adapter.out.redis;

import com.reservation.inventory.application.port.out.HoldQuota;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.platform.redis.RedisNamespace;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Açık tutma kotası Redis'te (ADR-0105).
 *
 * <pre>
 * inventory:hold-quota:{müşteri:sağlayıcı}   sorted set: üye = tutma, skor = bitiş (ms)
 * </pre>
 *
 * <p>Süresi geçen tutma sayılmaz: betik önce onları çıkarır. Küme son tutmanın bitişine kadar yaşar.
 */
@Component
class RedisHoldQuota implements HoldQuota {

    private static final Logger LOG = LoggerFactory.getLogger(RedisHoldQuota.class);

    /** KEYS: küme. ARGV: şimdi (ms), sınır, bitiş (ms), tutma. Ayrıldıysa 1, doluysa 0. */
    private static final RedisScript<Long> RESERVE = RedisScript.of("""
            redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[1])
            if redis.call('ZCARD', KEYS[1]) >= tonumber(ARGV[2]) then
              return 0
            end
            redis.call('ZADD', KEYS[1], ARGV[3], ARGV[4])
            local last = redis.call('ZRANGE', KEYS[1], -1, -1, 'WITHSCORES')
            redis.call('PEXPIREAT', KEYS[1], last[2])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final RedisNamespace namespace;
    private final Clock clock;

    RedisHoldQuota(StringRedisTemplate redis, RedisNamespace namespace, Clock clock) {
        this.redis = redis;
        this.namespace = namespace;
        this.clock = clock;
    }

    @Override
    public Reservation reserve(UUID customer, ProviderId provider, HoldId hold, int limit, Instant expiresAt) {
        try {
            Long reserved = redis.execute(
                    RESERVE,
                    List.of(key(customer, provider)),
                    String.valueOf(clock.millis()),
                    String.valueOf(limit),
                    String.valueOf(expiresAt.toEpochMilli()),
                    hold.toString());
            return Long.valueOf(1).equals(reserved) ? Reservation.RESERVED : Reservation.EXCEEDED;
        } catch (DataAccessException redisDown) {
            LOG.warn("Hold quota not read from Redis", redisDown);
            return Reservation.UNAVAILABLE;
        }
    }

    @Override
    public void release(UUID customer, ProviderId provider, HoldId hold) {
        try {
            redis.opsForZSet().remove(key(customer, provider), hold.toString());
        } catch (DataAccessException redisDown) {
            LOG.warn("Hold {} not removed from the quota, it expires with the hold", hold, redisDown);
        }
    }

    private String key(UUID customer, ProviderId provider) {
        return namespace.key("hold-quota", "{" + customer + ":" + provider.value() + "}");
    }
}
