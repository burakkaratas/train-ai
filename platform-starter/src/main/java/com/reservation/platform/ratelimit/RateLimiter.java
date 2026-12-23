package com.reservation.platform.ratelimit;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.logging.SecurityEvent;
import com.reservation.platform.ratelimit.RateLimitDecision.Allowed;
import com.reservation.platform.ratelimit.RateLimitDecision.Limited;
import com.reservation.platform.ratelimit.RateLimitDecision.Unavailable;
import com.reservation.platform.redis.RedisCircuitOpenException;
import com.reservation.platform.redis.RedisNamespace;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Çağıran başına istek sınırı (ADR-0077): sabit pencerede sayaç, Redis'te tek komut.
 *
 * <p><b>Sayaç:</b> anahtar pencereye bağlıdır ({@code gateway:rate:api:<çağıran>:<pencere no>}); Redis 8.8'in
 * {@code INCREX} komutu onu bir artırır, sınırı ({@code UBOUND}) aşacaksa artırmaz ve reddeder, süresini ilk artışta
 * pencerenin bitişine koyar ({@code PXAT ... ENX}). Okuma, karar ve yazma tek atomik komut: kopyalar aynı sayacı
 * paylaşır, yarış yok. Komut Lua betiğinin içinden çağrılır: Spring Data Redis bilinmeyen komutun dizi yanıtını
 * okuyamaz, betiğin sonucunu okur. Betik şablondan geçer: Redis'in devresi (ADR-0070) ve ACL kullanıcısı aynı.
 *
 * <p><b>Güvenlik olayı</b> (ADR-0060): reddedilen istek {@code excess_rate_limit_exceeded} WARN satırı yazar, ama
 * çağıran başına pencerede bir kez: aynı betik pencerenin süresiyle ikinci bir anahtar koyar ({@code SET NX}). Sınırı
 * zorlayan istemci saniyede binlerce satır üretmez; kaç istek reddedildiği metrikte. Satırda sınırın adı ve değeri,
 * kullanıcının kimliği MDC'den ({@code user.id}); token'sız istemcinin adresi yazılmaz (kişisel veri).
 *
 * <p><b>Redis yoksa istek geçer</b> (fail-open): sınır bir korumadır, Redis'in kesintisi bütün API'yi durdurmamalı.
 * Sonuç {@link Unavailable}; sayaç {@code outcome=unavailable}, log WARN (devre açıksa DEBUG: devre kendi açılışını
 * zaten loglar).
 *
 * <p>Metrik (ADR-0062): {@value #DECISIONS} ({@code rate_limit.policy}, {@code rate_limit.outcome}: {@code allowed},
 * {@code limited}, {@code unavailable}).
 */
public final class RateLimiter {

    public static final String DECISIONS = "reservation.rate_limit.decisions";
    public static final AttributeKey<String> POLICY = AttributeKey.stringKey("rate_limit.policy");
    public static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("rate_limit.outcome");

    private static final Logger LOG = LoggerFactory.getLogger(RateLimiter.class);

    /**
     * {@code [değer, uygulanan artış, ilk ret]}: artış 0 ise sınır doluydu, değer değişmedi; ilk ret 1 ise bu pencerede
     * çağıranın ilk reddi (ikinci anahtar yeni kondu).
     */
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> INCREMENT = new DefaultRedisScript<>("""
            local reply = redis.call('INCREX', KEYS[1], 'BYINT', 1, 'UBOUND', ARGV[1], 'PXAT', ARGV[2], 'ENX')
            if reply[2] == 1 then return {reply[1], 1, 0} end
            local first = redis.call('SET', KEYS[2], '1', 'NX', 'PXAT', ARGV[2])
            return {reply[1], 0, first and 1 or 0}
            """, List.class);

    private final StringRedisTemplate redis;
    private final RedisNamespace namespace;
    private final Map<String, RateLimitPolicy> policies;
    private final Clock clock;
    private final LongCounter decisionCounter;

    public RateLimiter(
            StringRedisTemplate redis,
            RedisNamespace namespace,
            RateLimitProperties properties,
            Clock clock,
            OpenTelemetry openTelemetry) {
        this.redis = redis;
        this.namespace = namespace;
        this.policies = Map.copyOf(properties.policies());
        this.clock = clock;
        this.decisionCounter = openTelemetry
                .getMeter(RateLimiter.class.getPackageName())
                .counterBuilder(DECISIONS)
                .setDescription("İstek sınırının kararları; outcome allowed, limited ya da unavailable")
                .setUnit("{request}")
                .build();
    }

    /**
     * Adı verilen sınırın ayarı; yoksa rotanın ilk isteğinde hata (rota yanlış yapılandırılmış).
     *
     * @throws SystemException {@code PLT-SYS-0003}: böyle bir sınır yok
     */
    private RateLimitPolicy policyNamed(String name) {
        RateLimitPolicy policy = policies.get(name);
        if (policy == null) {
            throw new SystemException(
                    PlatformErrorCodes.CONFIGURATION_INVALID, null, "reservation.rate-limit.policies", name);
        }
        return policy;
    }

    /**
     * Çağıranın bu penceredeki isteğini sayar.
     *
     * @param name sınırın adı ({@code reservation.rate-limit.policies.<ad>})
     * @param caller çağıranın kimliği, ör. {@code user:<sub>}; anahtarın parçası
     */
    public RateLimitDecision acquire(String name, String caller) {
        RateLimitPolicy policy = policyNamed(name);
        long now = clock.millis();
        long window = policy.window().toMillis();
        long number = now / window;
        long end = (number + 1) * window;
        String key = namespace.key("rate", name, caller, Long.toString(number));
        RateLimitDecision decision = count(name, key, policy.limit(), end, now);
        decisionCounter.add(1, Attributes.of(POLICY, name, OUTCOME, outcome(decision)));
        return decision;
    }

    private RateLimitDecision count(String name, String key, long limit, long end, long now) {
        try {
            List<?> reply =
                    redis.execute(INCREMENT, List.of(key, key + ":excess"), Long.toString(limit), Long.toString(end));
            if (reply == null || reply.size() != 3) {
                LOG.atWarn()
                        .addKeyValue("rate_limit.policy", name)
                        .log("Rate limit reply unreadable, request passes uncounted");
                return new Unavailable();
            }
            long value = ((Number) reply.get(0)).longValue();
            if (((Number) reply.get(1)).longValue() == 1) {
                return new Allowed(limit - value);
            }
            if (((Number) reply.get(2)).longValue() == 1) {
                SecurityEvent.EXCESS_RATE_LIMIT_EXCEEDED
                        .warn(LOG)
                        .addKeyValue("rate_limit.policy", name)
                        .addKeyValue("rate_limit.limit", limit)
                        .log("Rate limit exceeded, further requests in this window are rejected");
            }
            return new Limited(Duration.ofMillis(end - now));
        } catch (RedisCircuitOpenException open) {
            LOG.debug("Redis circuit open, request passes the rate limit uncounted", open);
            return new Unavailable();
        } catch (DataAccessException failure) {
            LOG.atWarn()
                    .addKeyValue("rate_limit.policy", name)
                    .setCause(failure)
                    .log("Rate limit counter unavailable, request passes uncounted");
            return new Unavailable();
        }
    }

    private static String outcome(RateLimitDecision decision) {
        return switch (decision) {
            case Allowed _ -> "allowed";
            case Limited _ -> "limited";
            case Unavailable _ -> "unavailable";
        };
    }
}
