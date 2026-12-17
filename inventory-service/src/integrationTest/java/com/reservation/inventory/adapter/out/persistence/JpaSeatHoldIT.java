package com.reservation.inventory.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSeat;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.SeatStatus;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.test.SqlStatements;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Redis kapalıyken tabloya yazılan tutma, gerçek PostgreSQL'de (ADR-0032). Testler bir işlemdir ve sonunda geri alınır;
 * yarış testi hariç: o iki ayrı işlem ister.
 */
@DataJpaTest
@Import({JpaResourceRepository.class, JpaEventRepository.class, JpaEventSeatRepository.class})
class JpaSeatHoldIT {

    private static final UUID ORHAN = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID AYSE = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID ZEYNEP = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");
    private static final Duration TTL = Duration.ofMinutes(10);
    private static final SectionCode A = new SectionCode("A");

    @Autowired
    private JpaResourceRepository resources;

    @Autowired
    private JpaEventRepository events;

    @Autowired
    private JpaEventSeatRepository seats;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private DataSource dataSource;

    private long clock = NOW.toEpochMilli();

    /** Tek bir koşullu {@code UPDATE}; koltuklar süre boyunca HELD, süre dolunca kimse dokunmadan AVAILABLE. */
    @Test
    void aHoldIsOneConditionalUpdateUntilItExpires() {
        Event event = publishedEventWithSeats();
        List<SeatId> two = seatIds(event).subList(0, 2);
        SeatHold hold = hold(event, AYSE, two);

        SqlStatements sql = SqlStatements.recording(entityManagerFactory);
        boolean held = seats.holdInDatabase(hold, NOW);

        assertThat(held).isTrue();
        assertThat(sql.statements()).singleElement().asString().startsWith("update event_seat");
        entityManager.clear();
        assertThat(statuses(event, NOW)).containsExactly(SeatStatus.HELD, SeatStatus.HELD, SeatStatus.AVAILABLE);
        assertThat(statuses(event, hold.expiresAt())).containsOnly(SeatStatus.AVAILABLE);
    }

    /** Biri tutulmuşsa yazılan satır koltuk sayısından az: {@code false}, çağıran işlemi geri alır. */
    @Test
    void aHeldSeatIsNotHeldAgainUntilItExpires() {
        Event event = publishedEventWithSeats();
        List<SeatId> ids = seatIds(event);
        assertThat(seats.holdInDatabase(hold(event, AYSE, List.of(ids.get(0))), NOW))
                .isTrue();

        assertThat(seats.holdInDatabase(hold(event, ZEYNEP, List.of(ids.get(1), ids.get(0))), NOW))
                .isFalse();
        assertThat(seats.holdInDatabase(hold(event, ZEYNEP, List.of(ids.get(0))), NOW.plus(TTL)))
                .isTrue();
    }

    @Test
    void aSoldSeatIsNotHeld() {
        Event event = publishedEventWithSeats();
        SeatId sold = seatIds(event).getFirst();
        entityManager
                .getEntityManager()
                .createNativeQuery("update event_seat set status = 'SOLD' where id = ?1")
                .setParameter(1, sold.value())
                .executeUpdate();

        assertThat(seats.holdInDatabase(hold(event, AYSE, List.of(sold)), NOW)).isFalse();
    }

    @Test
    void aHoldIsFoundUntilItExpiresAndReleased() {
        Event event = publishedEventWithSeats();
        SeatHold hold = hold(event, AYSE, seatIds(event).subList(1, 3));
        seats.holdInDatabase(hold, NOW);
        entityManager.clear();

        assertThat(seats.findHeldInDatabase(event.id(), hold.id(), NOW)).contains(hold);
        assertThat(seats.findHeldInDatabase(event.id(), hold.id(), hold.expiresAt()))
                .isEmpty();
        assertThat(seats.releaseInDatabase(event.id(), hold.id())).isEqualTo(2);
        entityManager.clear();
        assertThat(seats.findHeldInDatabase(event.id(), hold.id(), NOW)).isEmpty();
        assertThat(statuses(event, NOW)).containsOnly(SeatStatus.AVAILABLE);
    }

    @Test
    void seatsOfAnotherEventAreNotFound() {
        Event event = publishedEventWithSeats();
        Event other = publishedEventWithSeats();

        assertThat(seats.findByIds(other.id(), seatIds(event), NOW)).isEmpty();
        assertThat(seats.holdInDatabase(hold(other, AYSE, List.of(seatIds(event).getFirst())), NOW))
                .isFalse();
    }

    /**
     * Aynı koltuğa aynı anda iki tutma: ikincisi ilkinin satır kilidinde bekler, ilki bitince satırın yeni hâline bakar,
     * koşul tutmaz, yazmaz. Sıra rastlantıya bırakılmaz: ikincinin beklediği {@code pg_stat_activity}'den görülür.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void twoHoldsOfTheSameSeatAtOnceOneWins() throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        Event event = tx.execute(status -> publishedEventWithSeats());
        try {
            SeatId seat = tx.execute(status -> seatIds(event).getFirst());
            CountDownLatch firstHeld = new CountDownLatch(1);
            CountDownLatch commitFirst = new CountDownLatch(1);

            CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> tx.execute(status -> {
                boolean held = seats.holdInDatabase(hold(event, AYSE, List.of(seat)), NOW);
                firstHeld.countDown();
                await(commitFirst);
                return held;
            }));
            assertThat(firstHeld.await(15, TimeUnit.SECONDS)).isTrue();
            // Kendi işleminde (ADR-0033): dış bir işleme sarılsaydı, tutmayan yazma onu da geri alınacak diye
            // işaretlerdi.
            CompletableFuture<Boolean> second =
                    CompletableFuture.supplyAsync(() -> seats.holdInDatabase(hold(event, ZEYNEP, List.of(seat)), NOW));
            awaitLockWaiter();
            commitFirst.countDown();

            assertThat(first.get(15, TimeUnit.SECONDS)).isTrue();
            assertThat(second.get(15, TimeUnit.SECONDS)).isFalse();
        } finally {
            delete(event);
        }
    }

    /**
     * Eksik yazılan tutma geri alınır (ADR-0033): yedek yazma kendi işleminde, çağıranın geri alacağı bir işlem yok.
     * Geri alma depodan gelmeseydi 2. koltuk, kimsenin tutmadığı bir {@code hold_id} ile 10 dakika HELD kalırdı.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aPartlyWrittenHoldIsRolledBack() {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        Event event = tx.execute(status -> publishedEventWithSeats());
        try {
            List<SeatId> ids = seatIds(event);
            assertThat(seats.holdInDatabase(hold(event, AYSE, List.of(ids.get(0))), NOW))
                    .isTrue();

            assertThat(seats.holdInDatabase(hold(event, ZEYNEP, List.of(ids.get(1), ids.get(0))), NOW))
                    .isFalse();

            assertThat(statuses(event, NOW))
                    .containsExactly(SeatStatus.HELD, SeatStatus.AVAILABLE, SeatStatus.AVAILABLE);
        } finally {
            delete(event);
        }
    }

    private Event publishedEventWithSeats() {
        Resource resource = new Resource(
                ResourceId.newId(clock++),
                new ProviderId(ORHAN),
                "Kaynak",
                List.of(new Section(A, List.of(new SeatRow("1", 3)))),
                Duration.ZERO,
                null);
        resources.add(resource);
        Event event = new Event(
                EventId.newId(clock++),
                new ProviderId(ORHAN),
                "Konser",
                resource.id(),
                NOW.plus(Duration.ofDays(10)),
                NOW.plus(Duration.ofDays(10)).plus(Duration.ofHours(2)),
                Map.of(A, Money.of(BigDecimal.TEN, "TRY")),
                EventStatus.PUBLISHED,
                0);
        events.add(event);
        seats.createFor(event);
        entityManager.flush();
        return event;
    }

    private List<SeatId> seatIds(Event event) {
        return seats.findBySection(event.id(), A, NOW).stream()
                .map(EventSeat::id)
                .toList();
    }

    private List<SeatStatus> statuses(Event event, Instant at) {
        return seats.findBySection(event.id(), A, at).stream()
                .map(EventSeat::status)
                .toList();
    }

    private SeatHold hold(Event event, UUID holder, List<SeatId> ids) {
        return new SeatHold(HoldId.newId(clock++), event.id(), holder, ids, NOW.plus(TTL));
    }

    private void awaitLockWaiter() throws InterruptedException {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            Integer waiting = jdbc.queryForObject(
                    "select count(*) from pg_stat_activity where wait_event_type = 'Lock'"
                            + " and datname = current_database()",
                    Integer.class);
            if (waiting != null && waiting >= 1) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("a lock waiter expected within 15 seconds");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                throw new AssertionError("not released within 15 seconds");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    /** Yarış testi işlemsiz: kendi satırlarını siler, başka testlerin satırlarına dokunmaz. */
    private void delete(Event event) {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        UUID resource = event.resourceId().value();
        jdbc.update("delete from event_seat where event_id = ?", event.id().value());
        jdbc.update("delete from event_price where event_id = ?", event.id().value());
        jdbc.update("delete from event where id = ?", event.id().value());
        jdbc.update("delete from resource_row where resource_id = ?", resource);
        jdbc.update("delete from resource where id = ?", resource);
    }
}
