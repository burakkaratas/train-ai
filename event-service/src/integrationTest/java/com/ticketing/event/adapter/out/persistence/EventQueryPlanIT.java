package com.ticketing.event.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.Requester;
import com.ticketing.platform.test.QueryPlan;
import com.ticketing.platform.test.SqlStatements;
import com.ticketing.platform.test.TicketingPostgres;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Etkinlik listesinin sorgu planı (ADR-0025): PostgreSQL sayfayı birincil anahtar indeksinden, sırayla okur ve
 * {@code LIMIT}'e ulaşınca durur. Tabloyu baştan sona taramaz ({@code Seq Scan}), sonucu ayrıca sıralamaz
 * ({@code Sort}). Sorgu ya da indeks değişip plan bozulursa bu test kırılır.
 *
 * <p>Plan verinin miktarına bağlıdır: birkaç satırlık tabloda PostgreSQL haklı olarak tabloyu tarar. Bu yüzden tabloya
 * 100 bin satır yazılır ve istatistikleri güncellenir ({@code ANALYZE}). Satırlar gerçekten yazılmalı (commit):
 * {@code ANALYZE} başka bir bağlantıdan çalışır ve geri alınacak bir işlemin satırlarını görmez. Test bu yüzden işlem
 * açmaz ({@link Propagation#NOT_SUPPORTED}) ve bitince tabloyu boşaltır.
 *
 * <p>Dağılım: etkinliklerin beşte biri taslak, onda biri Orhan'ın. Okuyan Zeynep: başkasının taslaklarını görmez.
 */
@DataJpaTest
@Import(JpaEventRepository.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EventQueryPlanIT {

    private static final int ROWS = 100_000;
    private static final int PAGE = 20;
    private static final UUID ORHAN = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final Requester ZEYNEP = Requester.user(UUID.fromString("22222222-2222-4222-8222-222222222222"));

    @Autowired
    private JpaEventRepository repository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${ticketing.persistence.schema}")
    private String schema;

    @BeforeAll
    void fillTheTable() {
        // uuidv7(): PostgreSQL 18'in kendi UUID v7 üreteci; uygulamanın ürettiği kimliklerle aynı biçim.
        jdbc.update("""
                insert into event (id, organizer_id, name, venue, starts_at, capacity, status)
                select uuidv7(),
                       case when g % 10 = 0 then ? else gen_random_uuid() end,
                       'Etkinlik ' || g, 'Salon', now() + interval '30 days', 100,
                       case when g % 5 = 0 then 'DRAFT' else 'PUBLISHED' end
                from generate_series(1, ?) g""", ORHAN, ROWS);
        TicketingPostgres.analyze(schema, "event");
    }

    @AfterAll
    void emptyTheTable() {
        jdbc.update("delete from event");
        TicketingPostgres.analyze(schema, "event");
    }

    @Test
    void firstPageReadsThePrimaryKeyInOrder() {
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);

        assertThat(repository.findAfter(null, PAGE, ZEYNEP)).hasSize(PAGE);

        assertThat(sql.count()).as("%s", sql.statements()).isEqualTo(1);
        QueryPlan plan = QueryPlan.generic(schema, sql.single());
        assertThat(plan.text())
                .as("%s", plan)
                .contains("Limit", "Index Scan using event_pkey")
                .doesNotContain("Seq Scan", "Sort");
    }

    /** İmleç ({@code id > ?}) indeksin içinde aranır: önceki sayfalar okunup atılmaz ("keyset" sayfalama). */
    @Test
    void nextPageStartsAtTheCursorInTheIndex() {
        List<Event> first = repository.findAfter(null, PAGE, ZEYNEP);
        SqlStatements sql = SqlStatements.recording(entityManagerFactory);

        assertThat(repository.findAfter(first.getLast().id(), PAGE, ZEYNEP)).hasSize(PAGE);

        QueryPlan plan = QueryPlan.generic(schema, sql.single());
        assertThat(plan.text())
                .as("%s", plan)
                .contains("Index Scan using event_pkey", "Index Cond: (id > $1)")
                .doesNotContain("Seq Scan", "Sort");
    }
}
