package com.reservation.reporting.adapter.out.redis;

import com.reservation.platform.redis.RedisNamespace;
import com.reservation.reporting.application.port.out.ReconciliationLock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Günlük mutabakatın kilidi Redis'te (ADR-0087): {@code SET reporting:reconciliation:<gün> <kopyanın rastgele kimliği> NX EX 2 gün}. Günü
 * ilk yazan kopya karşılaştırır; anahtar iki gün sonra silinir (o gün bir daha karşılaştırılmaz, sonraki günlerin
 * anahtarı ayrı). Kilit bırakılmaz: tur bitince de gün "yapıldı" kalır.
 *
 * <p>Redis'e ulaşılamazsa kilit alınmamış sayılır, kopya atlar: iki kopyanın aynı günü iki kez karşılaştırması
 * metriği ve logu çiftlerdi. Bedeli: Redis o saatte kapalıysa o gün mutabakat yok (metrikte tur görünmez, log WARN);
 * yönetici günü elle karşılaştırabilir.
 */
@Component
class RedisReconciliationLock implements ReconciliationLock {

    static final Duration HELD_FOR = Duration.ofDays(2);

    private static final Logger LOG = LoggerFactory.getLogger(RedisReconciliationLock.class);

    private final StringRedisTemplate redis;
    private final RedisNamespace namespace;
    private final String instance;

    RedisReconciliationLock(StringRedisTemplate redis, RedisNamespace namespace) {
        this.redis = redis;
        this.namespace = namespace;
        this.instance = UUID.randomUUID().toString();
    }

    @Override
    public boolean acquire(LocalDate day) {
        try {
            return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(day), instance, HELD_FOR));
        } catch (DataAccessException unavailable) {
            LOG.atWarn()
                    .setCause(unavailable)
                    .addKeyValue("reporting.reconciliation.day", day)
                    .log("Reconciliation lock not acquired: Redis is unavailable");
            return false;
        }
    }

    String key(LocalDate day) {
        return namespace.key("reconciliation", day.toString());
    }
}
