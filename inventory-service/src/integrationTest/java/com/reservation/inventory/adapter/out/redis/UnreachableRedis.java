package com.reservation.inventory.adapter.out.redis;

import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.platform.redis.RedisNamespace;
import java.time.Clock;
import java.time.Duration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Ulaşılamayan bir Redis: kimsenin dinlemediği bir porta bağlanan gerçek adapter. Redis kapalıyken ne olduğunu,
 * paylaşılan Redis container'ını durdurmadan (başka testler onu kullanıyor) sınamak için.
 *
 * <p>Bağlantı fabrikası içeride kalır, bean olarak dışarı verilmez: context'te ikinci bir {@code RedisConnectionFactory}
 * olsaydı Spring Boot kendi fabrikasını kurmaz, uygulamanın bütün Redis'i bu ölü porta bağlanırdı. Spring bean'i
 * kapatırken {@link #close()}'u kendiliğinden çağırır ({@code AutoCloseable}).
 */
public final class UnreachableRedis implements AutoCloseable {

    private final LettuceConnectionFactory nowhere;

    public UnreachableRedis() {
        nowhere = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("localhost", 1),
                LettuceClientConfiguration.builder()
                        .commandTimeout(Duration.ofMillis(500))
                        .build());
        nowhere.afterPropertiesSet();
        nowhere.start();
    }

    /** Gerçek {@code RedisSlotHoldStore}, ulaşılamayan Redis'e bağlı. */
    public SlotHoldStore slotHoldStore(RedisNamespace namespace, Clock clock) {
        return new RedisSlotHoldStore(new StringRedisTemplate(nowhere), namespace, clock);
    }

    /** Gerçek {@code RedisQuantityHoldStore}, ulaşılamayan Redis'e bağlı. */
    public QuantityHoldStore quantityHoldStore(RedisNamespace namespace, Clock clock) {
        return new RedisQuantityHoldStore(new StringRedisTemplate(nowhere), namespace, clock);
    }

    @Override
    public void close() {
        nowhere.destroy();
    }
}
