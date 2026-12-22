package com.reservation.platform.redis;

import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisException;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Devre kesicili {@link StringRedisTemplate} (ADR-0070). Şablonun bütün yolları ({@code opsForValue()}, Lua betiği,
 * pipeline, {@code SessionCallback}) tek çekirdek metottan geçer: {@link #execute(RedisCallback, boolean, boolean)}.
 * Burası sarılınca Redis'e giden her komut devreden geçer; adapter'lar ve platformun kendi Redis kullanıcıları (hata
 * mesajı kopyası) değişmez. Pub/sub aboneliği ({@code RedisMessageListenerContainer}) şablondan geçmez, kendi yeniden
 * bağlanması var (ADR-0033).
 *
 * <p><b>Düşüş sayılan hata</b> ({@link #isRedisDown}): ulaşılamama ({@link RedisConnectionFailureException}: bağlantı
 * reddi, kopan bağlantı) ve komut süresi ({@link QueryTimeoutException}: Lettuce bağlantı kopukken komutu tamponlar,
 * 1 s sonra zaman aşımı). Redis ayakta ama komut hatalıysa (WRONGTYPE, NOSCRIPT, betik hatası: {@code RedisSystemException})
 * başarı sayılır: devre Redis'in yokluğunu ölçer, komutların doğruluğunu değil.
 *
 * <p><b>Devre açıkken</b> komut denenmez, {@link RedisCircuitOpenException} anında fırlar; çağıranın
 * {@code DataAccessException} yolu (ADR-0032: tabloya yaz) 1 s beklemeden çalışır. Bekleme süresi dolunca yarı açık:
 * birkaç komut gerçekten denenir, Redis döndüyse devre kapanır.
 */
public class ResilientStringRedisTemplate extends StringRedisTemplate {

    /** Devrenin adı; log ve metriklerde {@code service=redis}. */
    public static final String NAME = "redis";

    private final CircuitBreaker breaker;

    /** Verilen ayarla kendi devresini kurar; devre {@code breakers}'ın kaydına {@value #NAME} adıyla girer. */
    public ResilientStringRedisTemplate(
            RedisConnectionFactory connectionFactory,
            ReservationCircuitBreakers breakers,
            CircuitBreakerSettings settings) {
        this(connectionFactory, breakers.circuitBreaker(NAME, settings, ResilientStringRedisTemplate::isRedisDown));
    }

    ResilientStringRedisTemplate(RedisConnectionFactory connectionFactory, CircuitBreaker breaker) {
        super(connectionFactory);
        this.breaker = breaker;
    }

    /**
     * Redis'in yokluğu: ulaşılamama, komut süresi ve bağlantı kopukken reddedilen komut. Başka her hata Redis'in yanıtıdır.
     *
     * <p>Reddedilen komut (ADR-0073, {@link LettuceClientOptions}: {@code REJECT_COMMANDS}) Lettuce'tan düz
     * {@code RedisException} ("Currently not connected") olarak gelir ve Spring onu {@link RedisSystemException}'a sarar;
     * sunucunun döndürdüğü hata ise {@code RedisCommandExecutionException}'dır (WRONGTYPE, NOSCRIPT, betik hatası).
     * İstemci tarafında doğan her Lettuce hatası (kopuk, kapanmış bağlantı) yokluk sayılır.
     */
    public static boolean isRedisDown(Throwable failure) {
        return failure instanceof RedisConnectionFailureException
                || failure instanceof QueryTimeoutException
                || (failure instanceof RedisSystemException system && isClientSide(system.getCause()));
    }

    private static boolean isClientSide(@Nullable Throwable cause) {
        return cause instanceof RedisException && !(cause instanceof RedisCommandExecutionException);
    }

    /** Şablonun devresi; platformun testleri durumu buradan okur. */
    public CircuitBreaker circuitBreaker() {
        return breaker;
    }

    /** Devrenin durumu adıyla ({@code CLOSED}, {@code OPEN}, {@code HALF_OPEN}); Resilience4j tipini görmeyen servis testleri için. */
    public String circuitState() {
        return breaker.getState().name();
    }

    @Override
    public <T extends @Nullable Object> T execute(RedisCallback<T> action, boolean exposeConnection, boolean pipeline) {
        if (!breaker.tryAcquirePermission()) {
            throw RedisCircuitOpenException.open(breaker);
        }
        long start = breaker.getCurrentTimestamp();
        TimeUnit unit = breaker.getTimestampUnit();
        try {
            T result = super.execute(action, exposeConnection, pipeline);
            breaker.onSuccess(breaker.getCurrentTimestamp() - start, unit);
            return result;
        } catch (RuntimeException failure) {
            // Yüklem (isRedisDown) devrenin ayarında: düşüş olmayan hata onSuccess sayılır.
            breaker.onError(breaker.getCurrentTimestamp() - start, unit, failure);
            throw failure;
        }
    }
}
