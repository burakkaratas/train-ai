package com.reservation.inventory.adapter.out.redis;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.out.SlotHoldStore.Found;
import com.reservation.inventory.application.port.out.SlotHoldStore.Held;
import com.reservation.inventory.application.port.out.SlotHoldStore.HoldAttempt;
import com.reservation.inventory.application.port.out.SlotHoldStore.Missing;
import com.reservation.inventory.application.port.out.SlotHoldStore.Taken;
import com.reservation.inventory.application.port.out.SlotHoldStore.Unavailable;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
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

/** Slot tutmaları gerçek Redis'te: Lua betikleri, süreler, anahtar adları (ADR-0032). */
@SpringBootTest
class RedisSlotHoldStoreIT {

    private static final Duration TTL = Duration.ofMinutes(10);
    private static final UUID AYSE = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID ZEYNEP = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Autowired
    private RedisSlotHoldStore store;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private RedisNamespace namespace;

    @Autowired
    private Clock clock;

    private final EventId event = EventId.newId(System.currentTimeMillis());

    @Test
    void everySlotKeyCarriesTheHoldAndExpiresWithIt() {
        List<SlotId> slots = slots(2);
        SlotHold hold = hold(AYSE, slots);

        assertThat(store.hold(hold)).isInstanceOf(Held.class);

        for (SlotId slot : slots) {
            assertThat(redis.opsForValue().get(slotKey(slot)))
                    .isEqualTo(hold.id().toString());
            assertThat(redis.getExpire(slotKey(slot))).isBetween(TTL.toSeconds() - 5, TTL.toSeconds());
        }
        assertThat(redis.<String, String>opsForHash().entries(holdKey(hold)))
                .containsEntry("holder", AYSE.toString())
                .containsEntry("expiresAt", String.valueOf(hold.expiresAt().toEpochMilli()))
                .containsEntry("slots", slots.get(0) + "," + slots.get(1));
        assertThat(redis.getExpire(holdKey(hold))).isBetween(TTL.toSeconds() - 5, TTL.toSeconds());
    }

    /** Hepsi ya da hiçbiri: ortadaki slot tutulmuşsa baştaki ve sondaki de yazılmaz. */
    @Test
    void oneTakenSlotWritesNothing() {
        List<SlotId> slots = slots(3);
        store.hold(hold(AYSE, List.of(slots.get(1))));

        HoldAttempt attempt = store.hold(hold(ZEYNEP, slots));

        assertThat(attempt).isEqualTo(new Taken(Set.of(slots.get(1))));
        assertThat(redis.hasKey(slotKey(slots.get(0)))).isFalse();
        assertThat(redis.hasKey(slotKey(slots.get(2)))).isFalse();
    }

    @Test
    void aHoldIsFoundAndReleased() {
        SlotHold hold = hold(AYSE, slots(2));
        store.hold(hold);

        assertThat(store.find(event, hold.id())).isEqualTo(new Found(hold));
        assertThat(store.find(event, HoldId.newId(System.currentTimeMillis()))).isInstanceOf(Missing.class);

        store.release(hold);

        assertThat(store.find(event, hold.id())).isInstanceOf(Missing.class);
        assertThat(store.heldAmong(event, hold.slots())).contains(Set.of());
    }

    /**
     * Süresi dolup başkasınca tutulmuş slotu eski tutmanın sahibi bırakamaz: anahtar yalnızca hâlâ bu tutmanın
     * kimliğini taşıyorsa silinir.
     */
    @Test
    void releasingAnOldHoldLeavesTheNewHolderAlone() {
        SlotId slot = slots(1).getFirst();
        SlotHold old = hold(AYSE, List.of(slot));
        store.hold(old);
        redis.delete(slotKey(slot)); // süresi doldu
        SlotHold current = hold(ZEYNEP, List.of(slot));
        assertThat(store.hold(current)).isInstanceOf(Held.class);

        store.release(old);

        assertThat(redis.opsForValue().get(slotKey(slot)))
                .isEqualTo(current.id().toString());
    }

    @Test
    void heldSlotsAreReadInOneGo() {
        List<SlotId> slots = slots(4);
        store.hold(hold(AYSE, List.of(slots.get(0), slots.get(2))));

        assertThat(store.heldAmong(event, slots)).contains(Set.of(slots.get(0), slots.get(2)));
    }

    /** Hash tag: bir etkinliğin bütün anahtarları aynı yuvada; Cluster'da çok anahtarlı betik ancak böyle çalışır. */
    @Test
    void allKeysOfAnEventShareOneClusterSlot() {
        SlotHold hold = hold(AYSE, slots(3));
        int clusterSlot = SlotHash.getSlot(holdKey(hold));

        assertThat(hold.slots())
                .allSatisfy(slot -> assertThat(SlotHash.getSlot(slotKey(slot))).isEqualTo(clusterSlot));
        assertThat(holdKey(hold)).startsWith("inventory:hold:{" + event + "}:");
    }

    /** 50 istek aynı slota aynı anda: biri alır, 49'u geri çevrilir. */
    @Test
    void fiftyRequestsForOneSlotOneWins() throws Exception {
        SlotId slot = slots(1).getFirst();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<HoldAttempt>> attempts = IntStream.range(0, 50)
                    .mapToObj(i -> pool.submit(() -> {
                        start.await();
                        return store.hold(hold(UUID.randomUUID(), List.of(slot)));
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
            var down = nowhere.slotHoldStore(namespace, clock);
            SlotHold hold = hold(AYSE, slots(1));

            assertThat(down.hold(hold)).isInstanceOf(Unavailable.class);
            assertThat(down.find(event, hold.id())).isInstanceOf(Unavailable.class);
            assertThat(down.heldAmong(event, hold.slots())).isEmpty();
            down.release(hold);
        }
    }

    private SlotHold hold(UUID holder, List<SlotId> slots) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        return new SlotHold(HoldId.newId(now.toEpochMilli()), event, holder, slots, now.plus(TTL));
    }

    private static List<SlotId> slots(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> new SlotId(UUID.randomUUID()))
                .toList();
    }

    private String slotKey(SlotId slot) {
        return namespace.key("hold", "{" + event.value() + "}", "slot", slot.toString());
    }

    private String holdKey(SlotHold hold) {
        return namespace.key("hold", "{" + event.value() + "}", hold.id().toString());
    }
}
