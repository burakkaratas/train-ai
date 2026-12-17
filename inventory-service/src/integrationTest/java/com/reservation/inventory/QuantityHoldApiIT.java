package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** Havuzdan adet tutma, Redis'le (ADR-0040): tutma Redis'te, tabloya hiçbir şey yazılmaz. */
class QuantityHoldApiIT extends AbstractQuantityHoldApiIT {

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    @Override
    void assertStored(Hold hold) {
        assertThat(redis.<String, String>opsForHash()
                        .entries("inventory:hold:{" + event + "}:pool:" + hold.section() + ":" + hold.id()))
                .containsEntry("quantity", String.valueOf(hold.quantity()));
        assertThat(jdbc.queryForObject(
                        "select count(*) from pool_hold where event_id = ?", Integer.class, UUID.fromString(event)))
                .isZero();
    }
}
