package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.adapter.out.redis.UnreachableRedis;
import com.reservation.inventory.application.port.out.SeatHoldStore;
import com.reservation.platform.redis.RedisNamespace;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Koltuk tutma, Redis'e ulaşılamazken (ADR-0032): aynı akış, tutma tabloda. Uygulamanın kendi Redis'i çalışıyor
 * (hata kataloğu, sağlık); yalnızca tutma deposu kimsenin dinlemediği bir porta bağlı. Paylaşılan Redis container'ı
 * durdurulmaz: başka testler onu kullanıyor.
 */
class SeatHoldFallbackIT extends AbstractSeatHoldApiIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class RedisDown {

        @Bean
        UnreachableRedis unreachableRedis() {
            return new UnreachableRedis();
        }

        @Bean
        @Primary
        SeatHoldStore unreachableSeatHoldStore(
                UnreachableRedis unreachableRedis, RedisNamespace namespace, Clock clock) {
            return unreachableRedis.seatHoldStore(namespace, clock);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Override
    void assertStored(String holdId, List<String> seatIds) {
        assertThat(jdbc.queryForList(
                        "select id::text from event_seat where event_id = ? and hold_id = ? and held_until > now()",
                        String.class,
                        UUID.fromString(event),
                        UUID.fromString(holdId)))
                .containsExactlyInAnyOrderElementsOf(seatIds);
    }
}
