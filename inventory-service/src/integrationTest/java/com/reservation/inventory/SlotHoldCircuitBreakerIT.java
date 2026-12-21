package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.adapter.out.redis.SilentRedis;
import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.application.port.out.SlotHoldStore.Unavailable;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.platform.redis.RedisNamespace;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Slot tutma, Redis takılıyken (ADR-0070): Redis bağlantıyı kabul eder ama yanıt vermez; her komut komut süresini
 * (500 ms) bekleyip düşer. Üç düşüşten sonra devre açılır ve tutma Redis'i beklemeden tabloya yazılır. Akış
 * {@link AbstractSlotHoldApiIT}'in aynısı; tutmalar tabloda ({@code SlotHoldFallbackIT} gibi).
 */
class SlotHoldCircuitBreakerIT extends AbstractSlotHoldApiIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class RedisSilent {

        @Bean
        SilentRedis silentRedis() throws IOException {
            return new SilentRedis();
        }

        @Bean
        @Primary
        SlotHoldStore silentSlotHoldStore(SilentRedis silentRedis, RedisNamespace namespace, Clock clock) {
            return silentRedis.slotHoldStore(namespace, clock);
        }
    }

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    SilentRedis silentRedis;

    @Autowired
    RedisNamespace namespace;

    @Autowired
    Clock clock;

    @Override
    void assertStored(String holdId, List<String> slotIds) {
        assertThat(jdbc.queryForList(
                        "select id::text from event_slot where event_id = ? and hold_id = ? and held_until > now()",
                        String.class,
                        UUID.fromString(event),
                        UUID.fromString(holdId)))
                .containsExactlyInAnyOrderElementsOf(slotIds);
    }

    /**
     * Devre kapalıyken her çağrı komut süresini bekler ve {@code Unavailable} döner; üçüncüden sonra devre açılır,
     * dördüncü çağrı Redis'e hiç gitmez: aynı sonuç, süre komut süresinin çok altında. Kendi sessiz Redis'i, öbür
     * testlerin devre durumundan bağımsız.
     */
    @Test
    void onceTheCircuitIsOpenTheStoreNoLongerWaitsForRedis() throws IOException {
        try (SilentRedis own = new SilentRedis()) {
            SlotHoldStore store = own.slotHoldStore(namespace, clock);
            SlotHold hold = new SlotHold(
                    new HoldId(UUID.randomUUID()),
                    new EventId(UUID.randomUUID()),
                    UUID.randomUUID(),
                    List.of(new SlotId(UUID.randomUUID())),
                    Instant.now(clock).plus(Duration.ofMinutes(10)));

            for (int i = 0; i < 3; i++) {
                long started = System.nanoTime();
                assertThat(store.hold(hold)).isInstanceOf(Unavailable.class);
                assertThat(Duration.ofNanos(System.nanoTime() - started))
                        .as("devre kapalıyken %d. çağrı komut süresini bekler", i + 1)
                        .isGreaterThanOrEqualTo(Duration.ofMillis(SilentRedis.COMMAND_TIMEOUT_MILLIS - 50));
            }
            assertThat(own.template().circuitState()).isEqualTo("OPEN");

            long started = System.nanoTime();
            assertThat(store.hold(hold)).isInstanceOf(Unavailable.class);
            assertThat(Duration.ofNanos(System.nanoTime() - started))
                    .as("devre açıkken çağrı Redis'e gitmez")
                    .isLessThan(Duration.ofMillis(100));
        }
    }

    /** API üzerinden: devre açıldıktan sonra tutma isteği komut süresini beklemez ve yine tabloya yazılır. */
    @Test
    void aHoldRequestDoesNotWaitForTheCommandTimeoutOnceTheCircuitIsOpen() {
        List<String> slot = List.of(slotsOfA().getFirst().id());
        for (int i = 0; i < 3; i++) {
            release(ayse, hold(ayse, slot).id()).expectStatus().isNoContent();
        }
        assertThat(silentRedis.template().circuitState()).isEqualTo("OPEN");

        long started = System.nanoTime();
        Hold held = hold(ayse, slot);
        Duration took = Duration.ofNanos(System.nanoTime() - started);

        assertStored(held.id(), slot);
        assertThat(took).isLessThan(Duration.ofMillis(SilentRedis.COMMAND_TIMEOUT_MILLIS));
    }
}
