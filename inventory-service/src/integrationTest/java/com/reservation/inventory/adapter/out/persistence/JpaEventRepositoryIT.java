package com.reservation.inventory.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.platform.test.SqlStatements;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Kalıcılık adapter'ı, gerçek PostgreSQL'de (ADR-0024). {@code @DataJpaTest} yalnızca JPA katmanını açar: entity'ler,
 * Spring Data depoları, Flyway; web ve güvenlik yok. Veritabanı platform-starter'ın container'ıdır (ADR-0022), gömülü
 * bir H2 değil.
 *
 * <p>Her test bir işlemdir ve sonunda geri alınır (rollback): testler birbirinin verisini görmez. Tuzak: Hibernate SQL'i
 * işlem biterken yazar; geri alınan bir testte hiç yazmayabilir. Bu yüzden testler {@code flush()} ile SQL'i şimdi
 * yazdırır, {@code clear()} ile Hibernate'in önbelleğini boşaltır: sonraki okuma gerçekten veritabanından gelir.
 */
@DataJpaTest
@Import({JpaEventRepository.class, JpaResourceRepository.class})
class JpaEventRepositoryIT {

    private static final Instant STARTS_AT = Instant.parse("2030-06-01T18:00:00Z");
    private static final UUID ORHAN = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ZEYNEP = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Autowired
    private JpaEventRepository repository;

    @Autowired
    private JpaResourceRepository resources;

    @Autowired
    private TestEntityManager entityManager;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    /** Kimlikler zamana göre sıralı (UUID v7): her çağrı bir milisaniye sonrası. */
    private long clock = Instant.parse("2026-12-16T10:00:00Z").toEpochMilli();

    /** Etkinliklerin kaynağı (yabancı anahtar): A bölümü, tek sıra. */
    private final Resource resource = new Resource(
            ResourceId.newId(clock++),
            new ProviderId(ORHAN),
            "Harbiye",
            List.of(new Section(new SectionCode("A"), List.of(new SlotRow("1", 10)))),
            Duration.ZERO,
            null,
            null);

    /** İşlemsiz test ({@link #updateRequiresATransaction}) kaynağa gerek duymaz; yazsaydı satır geri alınmazdı. */
    @BeforeEach
    void storeTheResource() {
        if (TestTransaction.isActive()) {
            resources.add(resource);
            entityManager.flush();
        }
    }

    @Test
    void storesAndReadsAnEvent() {
        Event event = event(ORHAN, EventStatus.DRAFT);

        repository.add(event);
        flushAndClear();

        assertThat(repository.findById(event.id())).contains(event);
    }

    /**
     * {@code Persistable}: atanmış kimlikli yeni entity için önce SELECT yapılmaz, yalnızca INSERT (ADR-0024). Etkinlik
     * satırı ve bölüm başına bir fiyat satırı (ADR-0031).
     */
    @Test
    void addingWritesOnlyInserts() {
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);

        repository.add(event(ORHAN, EventStatus.DRAFT));
        entityManager.flush();

        assertThat(sql.statements())
                .satisfiesExactly(
                        event -> assertThat(event).startsWith("insert into event "),
                        price -> assertThat(price).startsWith("insert into event_price "));
    }

    /** Okunan entity değişince Hibernate {@code UPDATE} yazar ("dirty checking"); {@code save} gerekmez. */
    @Test
    void updateWritesTheNewState() {
        Event draft = event(ORHAN, EventStatus.DRAFT);
        repository.add(draft);
        flushAndClear();

        Event read = repository.findForUpdate(draft.id()).orElseThrow();
        Event stored = repository.update(read.publish(Requester.user(ORHAN)));
        flushAndClear();

        assertThat(stored.version()).isEqualTo(1);
        assertThat(repository.findById(draft.id()))
                .get()
                .extracting(Event::status, Event::version)
                .containsExactly(EventStatus.PUBLISHED, 1L);
    }

    /**
     * Güncelleme okunmuş entity'yi değiştirir ({@code getReferenceById}, persistence context'ten): yeniden okumaz,
     * tek bir {@code UPDATE} yazar (ADR-0024, ADR-0025). Sürüm {@code WHERE}'dedir ve artırılır (ADR-0028).
     */
    @Test
    void updateWritesASingleUpdateWithoutReadingAgain() {
        Event draft = event(ORHAN, EventStatus.DRAFT);
        repository.add(draft);
        flushAndClear();
        Event read = repository.findForUpdate(draft.id()).orElseThrow();
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);

        repository.update(read.publish(Requester.user(ORHAN)));

        assertThat(sql.count()).as("%s", sql.statements()).isEqualTo(1);
        assertThat(sql.single())
                .startsWith("update event")
                .contains("version=?")
                .endsWith("where id=? and version=?");
    }

    /**
     * Komutun okuması satırı kilitler (ADR-0028): PostgreSQL'de {@code for no key update}. Fiyatlar ayrı sorguda ve
     * kilitsiz: fiyat tablosu değişmez, kilitlenecek bir şey yok (ADR-0031).
     */
    @Test
    void findForUpdateLocksTheRow() {
        Event draft = event(ORHAN, EventStatus.DRAFT);
        repository.add(draft);
        flushAndClear();
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);

        assertThat(repository.findForUpdate(draft.id())).contains(draft);

        assertThat(sql.statements())
                .satisfiesExactly(
                        event -> assertThat(event).startsWith("select").contains(" for no key update"),
                        prices ->
                                assertThat(prices).contains("from event_price ").doesNotContain(" for "));
    }

    /** Hiçbir alan değişmediyse {@code UPDATE} yazılmaz, sürüm artmaz: ETag aynı kalır. */
    @Test
    void unchangedEventKeepsItsVersion() {
        Event draft = event(ORHAN, EventStatus.DRAFT);
        repository.add(draft);
        flushAndClear();
        Event read = repository.findForUpdate(draft.id()).orElseThrow();
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);

        assertThat(repository.update(read).version()).isZero();
        assertThat(sql.count()).isZero();
    }

    /**
     * İkinci savunma hattı (ADR-0028): kilit almadan okuyup yazan bir kod, satır bu arada değiştiyse eski hâli ezemez.
     * {@code UPDATE ... WHERE version = 0} hiçbir satıra dokunmaz; Spring bunu {@code ConcurrencyFailureException}'a
     * çevirir (yanıt 409). Burada satır, okunduktan sonra SQL ile değiştirilir.
     */
    @Test
    void staleWriteIsRefusedByTheVersion() {
        Event draft = event(ORHAN, EventStatus.DRAFT);
        repository.add(draft);
        flushAndClear();
        Event read = repository.findById(draft.id()).orElseThrow();
        entityManager
                .getEntityManager()
                .createNativeQuery("update event set version = version + 1 where id = ?1")
                .setParameter(1, draft.id().value())
                .executeUpdate();

        assertThatThrownBy(() -> repository.update(read.publish(Requester.user(ORHAN))))
                .isInstanceOf(ConcurrencyFailureException.class);
    }

    /** İşlem dışında güncelleme sessizce kaybolurdu; adapter bunu reddeder ({@code MANDATORY}). */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void updateRequiresATransaction() {
        Event event = event(ORHAN, EventStatus.DRAFT);

        assertThatThrownBy(() -> repository.update(event)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repository.findForUpdate(event.id()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /** Taslak yalnızca sahibine ve yöneticiye görünür; sıra kimliğe göre, imleçten sonrası (ADR-0011, ADR-0014). */
    @Test
    void listsWhatTheViewerMaySeeInIdOrder() {
        // Başka testlerin (EventApiIT) kalıcı satırları listeye karışmasın. Silme de testin işlemindedir, sonunda geri
        // alınır: başka testin verisi kaybolmaz.
        for (String table : new String[] {
            "pool_hold", "event_pool", "resource_occupancy", "event_slot", "sale", "event_price", "event"
        }) {
            entityManager
                    .getEntityManager()
                    .createNativeQuery("delete from " + table)
                    .executeUpdate();
        }
        Event orhanDraft = event(ORHAN, EventStatus.DRAFT);
        Event zeynepDraft = event(ZEYNEP, EventStatus.DRAFT);
        Event zeynepPublished = event(ZEYNEP, EventStatus.PUBLISHED);
        Event orhanCancelled = event(ORHAN, EventStatus.CANCELLED);
        for (Event event : new Event[] {orhanDraft, zeynepDraft, zeynepPublished, orhanCancelled}) {
            repository.add(event);
        }
        flushAndClear();

        assertThat(repository.findAfter(null, 10, Requester.user(ORHAN)))
                .containsExactly(orhanDraft, zeynepPublished, orhanCancelled);
        assertThat(repository.findAfter(null, 10, Requester.user(ZEYNEP)))
                .containsExactly(zeynepDraft, zeynepPublished, orhanCancelled);
        assertThat(repository.findAfter(null, 10, Requester.administrator(UUID.randomUUID())))
                .containsExactly(orhanDraft, zeynepDraft, zeynepPublished, orhanCancelled);

        assertThat(repository.findAfter(null, 2, Requester.user(ORHAN))).containsExactly(orhanDraft, zeynepPublished);
        assertThat(repository.findAfter(zeynepPublished.id(), 2, Requester.user(ORHAN)))
                .containsExactly(orhanCancelled);
    }

    private Event event(UUID provider, EventStatus status) {
        return new Event(
                EventId.newId(clock++),
                new ProviderId(provider),
                "Konser",
                resource.id(),
                STARTS_AT,
                STARTS_AT.plus(Duration.ofHours(2)),
                Map.of(new SectionCode("A"), Money.of(new BigDecimal("100"), "TRY")),
                status,
                0);
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
