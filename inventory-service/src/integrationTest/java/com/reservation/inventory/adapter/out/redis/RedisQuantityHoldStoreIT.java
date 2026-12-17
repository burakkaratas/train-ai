package com.reservation.inventory.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.out.QuantityHoldStore.Found;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Full;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Held;
import com.reservation.inventory.application.port.out.QuantityHoldStore.HoldAttempt;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Missing;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Unavailable;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.redis.RedisNamespace;
import io.lettuce.core.cluster.SlotHash;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Adet tutmaları gerçek Redis'te: Lua betikleri, sayaç, süreler, anahtar adları (ADR-0040). */
@SpringBootTest
class RedisQuantityHoldStoreIT {

    private static final Duration TTL = Duration.ofMinutes(10);
    private static final UUID AYSE = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID ZEYNEP = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final SectionCode SAHA = new SectionCode("SAHA");

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private RedisNamespace namespace;

    /** Elle ileri alınan saat: süresi geçen tutmaların düşülmesi beklemeden sınanır. */
    private final MovableClock clock = new MovableClock(Instant.now().truncatedTo(ChronoUnit.MILLIS));

    private RedisQuantityHoldStore store;

    private final EventId event = EventId.newId(System.currentTimeMillis());

    @BeforeEach
    void store() {
        store = new RedisQuantityHoldStore(redis, namespace, clock);
    }

    @Test
    void aHoldIsCountedStoredAndExpiresWithItsKeys() {
        QuantityHold hold = hold(AYSE, 4);

        assertThat(store.hold(hold, 20)).isInstanceOf(Held.class);

        assertThat(store.held(event, SAHA)).hasValue(4);
        assertThat(redis.<String, String>opsForHash().entries(holdKey(hold)))
                .containsEntry("holder", AYSE.toString())
                .containsEntry("quantity", "4")
                .containsEntry("expiresAt", String.valueOf(hold.expiresAt().toEpochMilli()));
        assertThat(redis.opsForZSet().score(setKey(), hold.id() + ":4"))
                .isEqualTo((double) hold.expiresAt().toEpochMilli());
        for (String key : List.of(setKey(), counterKey(), holdKey(hold))) {
            assertThat(redis.getExpire(key)).as(key).isBetween(TTL.toSeconds() - 5, TTL.toSeconds());
        }
    }

    /** Sınır: tutulanlar + istenen sınırı geçerse hiçbir şey yazılmaz, kaç yer kaldığı söylenir. */
    @Test
    void aHoldBeyondTheLimitWritesNothing() {
        store.hold(hold(AYSE, 8), 10);
        QuantityHold tooMany = hold(ZEYNEP, 3);

        HoldAttempt attempt = store.hold(tooMany, 10);

        assertThat(attempt).isEqualTo(new Full(2));
        assertThat(store.held(event, SAHA)).hasValue(8);
        assertThat(redis.hasKey(holdKey(tooMany))).isFalse();
        assertThat(store.hold(hold(ZEYNEP, 2), 10)).isInstanceOf(Held.class);
    }

    /** Süresi geçen tutma kimse silmeden sayaçtan düşer: bir sonraki istek düşer, yer geri gelir. */
    @Test
    void anExpiredHoldGivesItsPlacesBack() {
        store.hold(hold(AYSE, 10), 10);
        assertThat(store.hold(hold(ZEYNEP, 1), 10)).isEqualTo(new Full(0));

        clock.advance(TTL.plusMillis(1));

        assertThat(store.held(event, SAHA)).hasValue(0);
        assertThat(store.hold(hold(ZEYNEP, 10), 10)).isInstanceOf(Held.class);
        assertThat(store.held(event, SAHA)).hasValue(10);
    }

    @Test
    void aHoldIsFoundAndReleased() {
        QuantityHold hold = hold(AYSE, 3);
        store.hold(hold, 20);

        assertThat(store.find(event, SAHA, hold.id())).isEqualTo(new Found(hold));
        assertThat(store.find(event, SAHA, HoldId.newId(clock.millis()))).isInstanceOf(Missing.class);

        store.release(hold);

        assertThat(store.find(event, SAHA, hold.id())).isInstanceOf(Missing.class);
        assertThat(store.held(event, SAHA)).hasValue(0);
    }

    /**
     * Süresi dolup sayaçtan düşülmüş tutmayı bırakmak sayacı ikinci kez düşmez: yoksa başkasının tuttuğu yer boş
     * görünür, fazla satılırdı.
     */
    @Test
    void releasingAnExpiredHoldDoesNotSubtractTwice() {
        QuantityHold old = hold(AYSE, 5);
        store.hold(old, 10);
        clock.advance(TTL.plusMillis(1));
        store.hold(hold(ZEYNEP, 7), 10);

        store.release(old);

        assertThat(store.held(event, SAHA)).hasValue(7);
    }

    /** Hash tag: havuzun anahtarları etkinliğin öteki anahtarlarıyla aynı yuvada. */
    @Test
    void allKeysOfAPoolShareOneClusterSlot() {
        QuantityHold hold = hold(AYSE, 1);
        int clusterSlot = SlotHash.getSlot(holdKey(hold));

        assertThat(SlotHash.getSlot(setKey())).isEqualTo(clusterSlot);
        assertThat(SlotHash.getSlot(counterKey())).isEqualTo(clusterSlot);
        assertThat(holdKey(hold)).startsWith("inventory:hold:{" + event + "}:pool:SAHA:");
    }

    /** 30 istek, 20 yer, her biri 1 adet: tam 20'si tutar, sayaç 20'de durur. */
    @Test
    void thirtyRequestsForTwentyPlacesTwentyWin() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<HoldAttempt>> attempts = IntStream.range(0, 30)
                    .mapToObj(i -> pool.submit(() -> {
                        start.await();
                        return store.hold(hold(UUID.randomUUID(), 1), 20);
                    }))
                    .toList();
            start.countDown();

            long held = 0;
            for (Future<HoldAttempt> attempt : attempts) {
                if (attempt.get() instanceof Held) {
                    held++;
                }
            }
            assertThat(held).isEqualTo(20);
        }
        assertThat(store.held(event, SAHA)).hasValue(20);
    }

    /** Redis'e ulaşılamıyor: exception yok, sonuç söylüyor; use case tabloya düşer. */
    @Test
    void anUnreachableRedisIsReportedNotThrown() {
        try (UnreachableRedis nowhere = new UnreachableRedis()) {
            var down = nowhere.quantityHoldStore(namespace, clock);
            QuantityHold hold = hold(AYSE, 1);

            assertThat(down.hold(hold, 10)).isInstanceOf(Unavailable.class);
            assertThat(down.find(event, SAHA, hold.id())).isInstanceOf(Unavailable.class);
            assertThat(down.held(event, SAHA)).isEqualTo(OptionalInt.empty());
            down.release(hold);
        }
    }

    private QuantityHold hold(UUID holder, int quantity) {
        Instant now = clock.instant();
        return new QuantityHold(HoldId.newId(now.toEpochMilli()), event, SAHA, holder, quantity, now.plus(TTL));
    }

    private String setKey() {
        return namespace.key("hold", "{" + event.value() + "}", "pool", "SAHA", "holds");
    }

    private String counterKey() {
        return namespace.key("hold", "{" + event.value() + "}", "pool", "SAHA", "held");
    }

    private String holdKey(QuantityHold hold) {
        return namespace.key(
                "hold", "{" + event.value() + "}", "pool", "SAHA", hold.id().toString());
    }

    private static final class MovableClock extends Clock {

        private volatile Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
