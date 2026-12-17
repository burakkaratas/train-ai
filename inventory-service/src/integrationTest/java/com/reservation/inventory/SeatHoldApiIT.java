package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

/** Koltuk tutma, Redis'le (ADR-0032): tutma Redis'te, tabloya hiçbir şey yazılmaz. */
class SeatHoldApiIT extends AbstractSeatHoldApiIT {

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcTemplate jdbc;

    @Override
    void assertStored(String holdId, List<String> seatIds) {
        for (String seat : seatIds) {
            assertThat(redis.opsForValue().get("inventory:hold:{" + event + "}:seat:" + seat))
                    .isEqualTo(holdId);
        }
        assertThat(jdbc.queryForObject(
                        "select count(*) from event_seat where event_id = ? and hold_id is not null",
                        Integer.class,
                        UUID.fromString(event)))
                .isZero();
    }
}
