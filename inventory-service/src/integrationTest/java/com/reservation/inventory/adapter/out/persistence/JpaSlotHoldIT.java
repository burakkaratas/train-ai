package com.reservation.inventory.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.out.SaleOutcome;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.SlotSale;
import com.reservation.inventory.domain.SlotStatus;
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
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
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
@Import({JpaResourceRepository.class, JpaEventRepository.class, JpaEventSlotRepository.class, SaleRows.class})
// Slot satışı JdbcClient ile yazılır (ADR-0042); JPA dilimi onu kendiliğinden kurmaz.
@ImportAutoConfiguration({JdbcTemplateAutoConfiguration.class, JdbcClientAutoConfiguration.class})
class JpaSlotHoldIT {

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
    private JpaEventSlotRepository slots;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private DataSource dataSource;

    private long clock = NOW.toEpochMilli();

    /** Tek bir koşullu {@code UPDATE}; slotlar süre boyunca HELD, süre dolunca kimse dokunmadan AVAILABLE. */
    @Test
    void aHoldIsOneConditionalUpdateUntilItExpires() {
        Event event = publishedEventWithSlots();
        List<SlotId> two = slotIds(event).subList(0, 2);
        SlotHold hold = hold(event, AYSE, two);

        SqlStatements sql = SqlStatements.recording(entityManagerFactory);
        boolean held = slots.holdInDatabase(hold, NOW);

        assertThat(held).isTrue();
        assertThat(sql.statements()).singleElement().asString().startsWith("update event_slot");
        entityManager.clear();
        assertThat(statuses(event, NOW)).containsExactly(SlotStatus.HELD, SlotStatus.HELD, SlotStatus.AVAILABLE);
        assertThat(statuses(event, hold.expiresAt())).containsOnly(SlotStatus.AVAILABLE);
    }

    /** Biri tutulmuşsa yazılan satır slot sayısından az: {@code false}, çağıran işlemi geri alır. */
    @Test
    void aHeldSlotIsNotHeldAgainUntilItExpires() {
        Event event = publishedEventWithSlots();
        List<SlotId> ids = slotIds(event);
        assertThat(slots.holdInDatabase(hold(event, AYSE, List.of(ids.get(0))), NOW))
                .isTrue();

        assertThat(slots.holdInDatabase(hold(event, ZEYNEP, List.of(ids.get(1), ids.get(0))), NOW))
                .isFalse();
        assertThat(slots.holdInDatabase(hold(event, ZEYNEP, List.of(ids.get(0))), NOW.plus(TTL)))
                .isTrue();
    }

    @Test
    void aSoldSlotIsNotHeld() {
        Event event = publishedEventWithSlots();
        SlotId sold = slotIds(event).getFirst();
        entityManager
                .getEntityManager()
                .createNativeQuery("update event_slot set status = 'SOLD' where id = ?1")
                .setParameter(1, sold.value())
                .executeUpdate();

        assertThat(slots.holdInDatabase(hold(event, AYSE, List.of(sold)), NOW)).isFalse();
    }

    @Test
    void aHoldIsFoundUntilItExpiresAndReleased() {
        Event event = publishedEventWithSlots();
        SlotHold hold = hold(event, AYSE, slotIds(event).subList(1, 3));
        slots.holdInDatabase(hold, NOW);
        entityManager.clear();

        assertThat(slots.findHeldInDatabase(event.id(), hold.id(), NOW)).contains(hold);
        assertThat(slots.findHeldInDatabase(event.id(), hold.id(), hold.expiresAt()))
                .isEmpty();
        assertThat(slots.releaseInDatabase(event.id(), hold.id())).isEqualTo(2);
        entityManager.clear();
        assertThat(slots.findHeldInDatabase(event.id(), hold.id(), NOW)).isEmpty();
        assertThat(statuses(event, NOW)).containsOnly(SlotStatus.AVAILABLE);
    }

    @Test
    void slotsOfAnotherEventAreNotFound() {
        Event event = publishedEventWithSlots();
        Event other = publishedEventWithSlots();

        assertThat(slots.findByIds(other.id(), slotIds(event), NOW)).isEmpty();
        assertThat(slots.holdInDatabase(hold(other, AYSE, List.of(slotIds(event).getFirst())), NOW))
                .isFalse();
    }

    /**
     * Aynı slota aynı anda iki tutma: ikincisi ilkinin satır kilidinde bekler, ilki bitince satırın yeni hâline bakar,
     * koşul tutmaz, yazmaz. Sıra rastlantıya bırakılmaz: ikincinin beklediği {@code pg_stat_activity}'den görülür.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void twoHoldsOfTheSameSlotAtOnceOneWins() throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        Event event = tx.execute(status -> publishedEventWithSlots());
        try {
            SlotId slot = tx.execute(status -> slotIds(event).getFirst());
            CountDownLatch firstHeld = new CountDownLatch(1);
            CountDownLatch commitFirst = new CountDownLatch(1);

            CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(() -> tx.execute(status -> {
                boolean held = slots.holdInDatabase(hold(event, AYSE, List.of(slot)), NOW);
                firstHeld.countDown();
                await(commitFirst);
                return held;
            }));
            assertThat(firstHeld.await(15, TimeUnit.SECONDS)).isTrue();
            // Kendi işleminde (ADR-0033): dış bir işleme sarılsaydı, tutmayan yazma onu da geri alınacak diye
            // işaretlerdi.
            CompletableFuture<Boolean> second =
                    CompletableFuture.supplyAsync(() -> slots.holdInDatabase(hold(event, ZEYNEP, List.of(slot)), NOW));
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
     * Geri alma depodan gelmeseydi 2. slot, kimsenin tutmadığı bir {@code hold_id} ile 10 dakika HELD kalırdı.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aPartlyWrittenHoldIsRolledBack() {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        Event event = tx.execute(status -> publishedEventWithSlots());
        try {
            List<SlotId> ids = slotIds(event);
            assertThat(slots.holdInDatabase(hold(event, AYSE, List.of(ids.get(0))), NOW))
                    .isTrue();

            assertThat(slots.holdInDatabase(hold(event, ZEYNEP, List.of(ids.get(1), ids.get(0))), NOW))
                    .isFalse();

            assertThat(statuses(event, NOW))
                    .containsExactly(SlotStatus.HELD, SlotStatus.AVAILABLE, SlotStatus.AVAILABLE);
        } finally {
            delete(event);
        }
    }

    /**
     * Satış (ADR-0042): satış satırı ve slotlar tek işlemde. Bu tutmanın kendi tablo tutması (Redis kapalıyken yazılmış)
     * satışla kalkar; satılan slotlar sıra ve numara sırasıyla okunur, ikinci satış hiçbir şey yazmaz.
     */
    @Test
    void aSaleMarksTheSlotsSoldAndReplacesTheirDatabaseHold() {
        Event event = publishedEventWithSlots();
        List<SlotId> ids = slotIds(event);
        SlotHold hold = hold(event, AYSE, List.of(ids.get(2), ids.get(0)));
        slots.holdInDatabase(hold, NOW);
        SlotSale sale = sale(hold, event);

        assertThat(slots.sell(sale, NOW)).isEqualTo(SaleOutcome.SOLD);
        assertThat(slots.sell(sale, NOW)).isEqualTo(SaleOutcome.ALREADY_SOLD);
        entityManager.clear();

        assertThat(statuses(event, NOW)).containsExactly(SlotStatus.SOLD, SlotStatus.AVAILABLE, SlotStatus.SOLD);
        assertThat(slots.findHeldInDatabase(event.id(), hold.id(), NOW)).isEmpty();
        assertThat(slots.findSale(hold.id())).hasValueSatisfying(found -> {
            assertThat(found.slots()).containsExactly(ids.get(0), ids.get(2));
            assertThat(found.price()).isEqualTo(Money.of(new BigDecimal("20"), "TRY"));
            assertThat(found.holderId()).isEqualTo(AYSE);
            assertThat(found.soldBy()).isEqualTo("booking-service");
        });
    }

    /**
     * Başkasının geçerli tablo tutması (Redis ile tablonun birbirini görmediği an) satışı engeller; hepsi ya da hiçbiri:
     * satış satırı ve öbür slot da geri alınır. Kendi işleminde: dış işleme sarılı olsaydı geri alma görünmezdi.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aLiveHoldOfSomeoneElseFailsTheWholeSale() {
        TransactionTemplate tx = new TransactionTemplate(transactions);
        Event event = tx.execute(status -> publishedEventWithSlots());
        try {
            List<SlotId> ids = slotIds(event);
            assertThat(slots.holdInDatabase(hold(event, ZEYNEP, List.of(ids.get(1))), NOW))
                    .isTrue();
            SlotSale sale = sale(hold(event, AYSE, List.of(ids.get(0), ids.get(1))), event);

            assertThat(slots.sell(sale, NOW)).isEqualTo(SaleOutcome.LOST);

            assertThat(statuses(event, NOW))
                    .containsExactly(SlotStatus.AVAILABLE, SlotStatus.HELD, SlotStatus.AVAILABLE);
            assertThat(slots.findSale(sale.holdId())).isEmpty();
            assertThat(slots.sell(sale(hold(event, AYSE, List.of(ids.get(1))), event), NOW.plus(TTL)))
                    .isEqualTo(SaleOutcome.SOLD);
        } finally {
            delete(event);
        }
    }

    private static SlotSale sale(SlotHold hold, Event event) {
        return new SlotSale(
                hold.id(),
                event.id(),
                hold.holderId(),
                hold.slots(),
                Money.of(BigDecimal.TEN.multiply(BigDecimal.valueOf(hold.slots().size())), "TRY"),
                "booking-service",
                NOW);
    }

    private Event publishedEventWithSlots() {
        Resource resource = new Resource(
                ResourceId.newId(clock++),
                new ProviderId(ORHAN),
                "Kaynak",
                List.of(new Section(A, List.of(new SlotRow("1", 3)))),
                Duration.ZERO,
                null,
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
        slots.createFor(event);
        entityManager.flush();
        return event;
    }

    private List<SlotId> slotIds(Event event) {
        return slots.findBySection(event.id(), A, NOW).stream()
                .map(EventSlot::id)
                .toList();
    }

    private List<SlotStatus> statuses(Event event, Instant at) {
        return slots.findBySection(event.id(), A, at).stream()
                .map(EventSlot::status)
                .toList();
    }

    private SlotHold hold(Event event, UUID holder, List<SlotId> ids) {
        return new SlotHold(HoldId.newId(clock++), event.id(), holder, ids, NOW.plus(TTL));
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
        jdbc.update("delete from event_slot where event_id = ?", event.id().value());
        jdbc.update("delete from sale where event_id = ?", event.id().value());
        jdbc.update("delete from event_price where event_id = ?", event.id().value());
        jdbc.update("delete from event where id = ?", event.id().value());
        jdbc.update("delete from resource_row where resource_id = ?", resource);
        jdbc.update("delete from resource where id = ?", resource);
    }
}
