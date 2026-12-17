package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.adapter.out.redis.UnreachableRedis;
import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.platform.redis.RedisNamespace;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Havuzdan adet tutma, Redis'e ulaşılamazken (ADR-0040): aynı akış, tutma {@code pool_hold} tablosunda. Kural
 * aynı: tutulanlar kapasiteyi geçemez; sayım satır kilidiyle sıraya girer.
 */
class QuantityHoldFallbackIT extends AbstractQuantityHoldApiIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class RedisDown {

        @Bean
        UnreachableRedis unreachableRedis() {
            return new UnreachableRedis();
        }

        @Bean
        @Primary
        QuantityHoldStore unreachableQuantityHoldStore(
                UnreachableRedis unreachableRedis, RedisNamespace namespace, Clock clock) {
            return unreachableRedis.quantityHoldStore(namespace, clock);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Override
    void assertStored(Hold hold) {
        assertThat(jdbc.queryForObject(
                        "select quantity from pool_hold where id = ? and event_id = ? and section = ?"
                                + " and held_until > now()",
                        Integer.class,
                        UUID.fromString(hold.id()),
                        UUID.fromString(event),
                        hold.section()))
                .isEqualTo(hold.quantity());
    }
}
