package com.reservation.inventory.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.SlotStatus;
import com.reservation.platform.test.SqlStatements;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;

/**
 * Kaynak ve slot adapter'ları, gerçek PostgreSQL'de (ADR-0031). Her test bir işlemdir ve sonunda geri alınır.
 */
@DataJpaTest
@Import({JpaResourceRepository.class, JpaEventRepository.class, JpaEventSlotRepository.class, SaleRows.class})
// Slot satışı JdbcClient ile yazılır (ADR-0042); JPA dilimi onu kendiliğinden kurmaz.
@ImportAutoConfiguration({JdbcTemplateAutoConfiguration.class, JdbcClientAutoConfiguration.class})
class JpaResourceAndSlotRepositoryIT {

    private static final UUID ORHAN = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Instant STARTS_AT = Instant.parse("2030-06-01T18:00:00Z");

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

    private long clock = Instant.parse("2026-12-17T10:00:00Z").toEpochMilli();

    /** Bölümler ve sıralar tanımlandığı sırayla geri gelir ({@code position}); bölüm sırası da korunur. */
    @Test
    void aResourceIsReadBackInItsOrder() {
        Resource resource = resource(
                new Section(new SectionCode("BALKON"), List.of(new SlotRow("2", 5), new SlotRow("1", 4))),
                new Section(new SectionCode("A"), List.of(new SlotRow("1", 10))));

        resources.add(resource);
        flushAndClear();

        assertThat(resources.findById(resource.id())).contains(resource);
    }

    /**
     * 20.000 slot (100 sıra x 200), tek bir SQL cümlesi: {@code INSERT ... SELECT} ve {@code generate_series}. Slot
     * başına bir {@code INSERT} olsaydı 20.000 cümle, ağda 20.000 gidiş dönüş.
     */
    @Test
    void twentyThousandSlotsAreOneStatement() {
        List<SlotRow> rows = new ArrayList<>();
        for (int row = 1; row <= 100; row++) {
            rows.add(new SlotRow(String.valueOf(row), SlotRow.MAX_SLOTS));
        }
        Resource resource = resource(new Section(new SectionCode("A"), rows));
        resources.add(resource);
        Event event = event(resource);
        events.add(event);
        entityManager.flush();

        SqlStatements sql = SqlStatements.recording(entityManagerFactory);
        int created = slots.createFor(event);

        assertThat(created).isEqualTo(Resource.MAX_SLOTS);
        assertThat(sql.statements()).singleElement().asString().startsWith("insert into event_slot ");
    }

    /**
     * Slotlar sıranın kaynaktaki yerine göre sıralı, metnine göre değil: "10" sırası "2"den sonra gelir. Bölüm süzülür,
     * hepsi AVAILABLE ve her birinin kimliği var.
     */
    @Test
    void slotsAreListedInRowOrder() {
        List<SlotRow> rows = new ArrayList<>();
        for (int row = 1; row <= 10; row++) {
            rows.add(new SlotRow(String.valueOf(row), 2));
        }
        Resource resource = resource(
                new Section(new SectionCode("A"), rows),
                new Section(new SectionCode("B"), List.of(new SlotRow("1", 3))));
        resources.add(resource);
        Event event = event(resource);
        events.add(event);
        slots.createFor(event);
        flushAndClear();

        List<EventSlot> a = slots.findBySection(event.id(), new SectionCode("A"), STARTS_AT);

        assertThat(a).hasSize(20);
        assertThat(a)
                .extracting(slot -> slot.row() + "-" + slot.number())
                .startsWith("1-1", "1-2", "2-1")
                .endsWith("10-2");
        assertThat(a).extracting(EventSlot::status).containsOnly(SlotStatus.AVAILABLE);
        assertThat(a).extracting(slot -> slot.id().value()).doesNotHaveDuplicates();
        assertThat(slots.findBySection(event.id(), new SectionCode("B"), STARTS_AT))
                .hasSize(3);
    }

    private Resource resource(Section... sections) {
        return new Resource(
                ResourceId.newId(clock++),
                new ProviderId(ORHAN),
                "Kaynak",
                List.of(sections),
                Duration.ofMinutes(15),
                null,
                null);
    }

    private Event event(Resource resource) {
        Map<SectionCode, Money> prices = new HashMap<>();
        resource.sectionCodes().forEach(code -> prices.put(code, Money.of(BigDecimal.TEN, "TRY")));
        return new Event(
                EventId.newId(clock++),
                new ProviderId(ORHAN),
                "Konser",
                resource.id(),
                STARTS_AT,
                STARTS_AT.plus(Duration.ofHours(2)),
                prices,
                EventStatus.PUBLISHED,
                0);
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
