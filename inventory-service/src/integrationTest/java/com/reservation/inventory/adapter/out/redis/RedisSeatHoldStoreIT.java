package com.reservation.inventory.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.out.SeatHoldStore.Found;
import com.reservation.inventory.application.port.out.SeatHoldStore.Held;
import com.reservation.inventory.application.port.out.SeatHoldStore.HoldAttempt;
import com.reservation.inventory.application.port.out.SeatHoldStore.Missing;
import com.reservation.inventory.application.port.out.SeatHoldStore.Taken;
import com.reservation.inventory.application.port.out.SeatHoldStore.Unavailable;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import com.reservation.platform.redis.RedisNamespace;
import io.lettuce.core.cluster.SlotHash;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Koltuk tutmaları gerçek Redis'te: Lua betikleri, süreler, anahtar adları (ADR-0032). */
@SpringBootTest
class RedisSeatHoldStoreIT {

    private static final Duration TTL = Duration.ofMinutes(10);
    private static final UUID AYSE = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID ZEYNEP = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Autowired
    private RedisSeatHoldStore store;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private RedisNamespace namespace;

    @Autowired
    private Clock clock;

    private final EventId event = EventId.newId(System.currentTimeMillis());

    @Test
    void everySeatKeyCarriesTheHoldAndExpiresWithIt() {
        List<SeatId> seats = seats(2);
        SeatHold hold = hold(AYSE, seats);

        assertThat(store.hold(hold)).isInstanceOf(Held.class);

        for (SeatId seat : seats) {
            assertThat(redis.opsForValue().get(seatKey(seat)))
                    .isEqualTo(hold.id().toString());
            assertThat(redis.getExpire(seatKey(seat))).isBetween(TTL.toSeconds() - 5, TTL.toSeconds());
        }
        assertThat(redis.<String, String>opsForHash().entries(holdKey(hold)))
                .containsEntry("holder", AYSE.toString())
                .containsEntry("expiresAt", String.valueOf(hold.expiresAt().toEpochMilli()))
                .containsEntry("seats", seats.get(0) + "," + seats.get(1));
        assertThat(redis.getExpire(holdKey(hold))).isBetween(TTL.toSeconds() - 5, TTL.toSeconds());
    }

    /** Hepsi ya da hiçbiri: ortadaki koltuk tutulmuşsa baştaki ve sondaki de yazılmaz. */
    @Test
    void oneTakenSeatWritesNothing() {
        List<SeatId> seats = seats(3);
        store.hold(hold(AYSE, List.of(seats.get(1))));

        HoldAttempt attempt = store.hold(hold(ZEYNEP, seats));

        assertThat(attempt).isEqualTo(new Taken(Set.of(seats.get(1))));
        assertThat(redis.hasKey(seatKey(seats.get(0)))).isFalse();
        assertThat(redis.hasKey(seatKey(seats.get(2)))).isFalse();
    }

    @Test
    void aHoldIsFoundAndReleased() {
        SeatHold hold = hold(AYSE, seats(2));
        store.hold(hold);

        assertThat(store.find(event, hold.id())).isEqualTo(new Found(hold));
        assertThat(store.find(event, HoldId.newId(System.currentTimeMillis()))).isInstanceOf(Missing.class);

        store.release(hold);

        assertThat(store.find(event, hold.id())).isInstanceOf(Missing.class);
        assertThat(store.heldAmong(event, hold.seats())).contains(Set.of());
    }

    /**
     * Süresi dolup başkasınca tutulmuş koltuğu eski tutmanın sahibi bırakamaz: anahtar yalnızca hâlâ bu tutmanın
     * kimliğini taşıyorsa silinir.
     */
    @Test
    void releasingAnOldHoldLeavesTheNewHolderAlone() {
        SeatId seat = seats(1).getFirst();
        SeatHold old = hold(AYSE, List.of(seat));
        store.hold(old);
        redis.delete(seatKey(seat)); // süresi doldu
        SeatHold current = hold(ZEYNEP, List.of(seat));
        assertThat(store.hold(current)).isInstanceOf(Held.class);

        store.release(old);

        assertThat(redis.opsForValue().get(seatKey(seat)))
                .isEqualTo(current.id().toString());
    }

    @Test
    void heldSeatsAreReadInOneGo() {
        List<SeatId> seats = seats(4);
        store.hold(hold(AYSE, List.of(seats.get(0), seats.get(2))));

        assertThat(store.heldAmong(event, seats)).contains(Set.of(seats.get(0), seats.get(2)));
    }

    /** Hash tag: bir etkinliğin bütün anahtarları aynı yuvada; Cluster'da çok anahtarlı betik ancak böyle çalışır. */
    @Test
    void allKeysOfAnEventShareOneClusterSlot() {
        SeatHold hold = hold(AYSE, seats(3));
        int slot = SlotHash.getSlot(holdKey(hold));

        assertThat(hold.seats())
                .allSatisfy(seat -> assertThat(SlotHash.getSlot(seatKey(seat))).isEqualTo(slot));
        assertThat(holdKey(hold)).startsWith("inventory:hold:{" + event + "}:");
    }

    /** 50 istek aynı koltuğa aynı anda: biri alır, 49'u geri çevrilir. */
    @Test
    void fiftyRequestsForOneSeatOneWins() throws Exception {
        SeatId seat = seats(1).getFirst();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<HoldAttempt>> attempts = IntStream.range(0, 50)
                    .mapToObj(i -> pool.submit(() -> {
                        start.await();
                        return store.hold(hold(UUID.randomUUID(), List.of(seat)));
                    }))
                    .toList();
            start.countDown();

            long held = 0;
            for (Future<HoldAttempt> attempt : attempts) {
                if (attempt.get() instanceof Held) {
                    held++;
                }
            }
            assertThat(held).isEqualTo(1);
        }
    }

    /** Redis'e ulaşılamıyor: exception yok, sonuç söylüyor; use case tabloya düşer. */
    @Test
    void anUnreachableRedisIsReportedNotThrown() {
        try (UnreachableRedis nowhere = new UnreachableRedis()) {
            var down = nowhere.seatHoldStore(namespace, clock);
            SeatHold hold = hold(AYSE, seats(1));

            assertThat(down.hold(hold)).isInstanceOf(Unavailable.class);
            assertThat(down.find(event, hold.id())).isInstanceOf(Unavailable.class);
            assertThat(down.heldAmong(event, hold.seats())).isEmpty();
            down.release(hold);
        }
    }

    private SeatHold hold(UUID holder, List<SeatId> seats) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        return new SeatHold(HoldId.newId(now.toEpochMilli()), event, holder, seats, now.plus(TTL));
    }

    private static List<SeatId> seats(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new SeatId(UUID.randomUUID()))
                .toList();
    }

    private String seatKey(SeatId seat) {
        return namespace.key("hold", "{" + event.value() + "}", "seat", seat.toString());
    }

    private String holdKey(SeatHold hold) {
        return namespace.key("hold", "{" + event.value() + "}", hold.id().toString());
    }
}
