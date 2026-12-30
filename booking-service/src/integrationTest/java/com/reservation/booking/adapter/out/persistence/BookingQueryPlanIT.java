package com.reservation.booking.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.QueryPlan;
import com.reservation.platform.test.ReservationPostgres;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.Configuration;
import org.flywaydb.core.api.migration.Context;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterUtils;

/**
 * Rezervasyon sorgularının planı, partition'lı tabloda (ADR-0025, ADR-0052). SQL deponun kendisi
 * ({@link JdbcBookingRepository}); plan {@code EXPLAIN (GENERIC_PLAN)}: sürücünün hazırlanmış sorguya geçtikten sonra
 * kullanabileceği, parametresiz plan.
 *
 * <p>Tabloya 100 bin satır yazılır (2000 müşteri; her onuncusu onaylı ve kendi etkinliğinde) ve istatistikleri güncellenir:
 * birkaç satırlık tabloda PostgreSQL haklı olarak tabloyu tarar; onaylı satır yoksa iki kısmi indeks (V12) de boş olur
 * ve planlayıcı aralarında rastgele seçer; onaylıların hepsi tek etkinlikteyse kimlik sırasındaki birincil anahtar daha
 * ucuzdur. Satırlar commit edilir; test bitince silinir.
 */
@SpringBootTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookingQueryPlanIT {

    private static final int ROWS = 100_000;

    /** Bu testin satırlarının işareti: silerken yalnızca onlar (onaylı satırların etkinlikleri aynı önekte). */
    private static final UUID EVENT = UUID.fromString("019b2a00-0000-7000-8000-00000000b002");

    private static final String CONFIRMED_EVENTS = "019b2a00-0000-7000-8000-0001%";

    /** Sağlayıcı zorunlu (V6, ADR-0057); planı etkilemez. */
    private static final UUID PROVIDER = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Flyway flyway;

    @Value("${reservation.persistence.schema}")
    private String schema;

    @BeforeAll
    void fillTheTable() {
        // uuidv7(): PostgreSQL 18'in UUIDv7 üreteci; kimlikler bu ayın partition'ına düşer.
        jdbc.update("""
                insert into booking (id, customer_id, provider_id, kind, hold_id, event_id, price_amount,
                                     price_currency, status, payment_id, expires_at, created_at)
                select uuidv7(), ('00000000-0000-4000-8000-' || lpad((g % 2000)::text, 12, '0'))::uuid, ?, 'SLOT',
                       gen_random_uuid(),
                       case when g % 10 = 0 then ('019b2a00-0000-7000-8000-0001' || lpad(g::text, 8, '0'))::uuid
                            else ? end,
                       10, 'EUR', case when g % 10 = 0 then 'CONFIRMED' else 'PENDING_PAYMENT' end,
                       case when g % 10 = 0 then gen_random_uuid() end, now(), now()
                  from generate_series(1, ?) g""", PROVIDER, EVENT, ROWS);
        jdbc.update(
                "insert into booking_hold (hold_id, booking_id) select hold_id, id from booking where event_id = ?",
                EVENT);
        ReservationPostgres.analyze(schema, "booking");
        ReservationPostgres.analyze(schema, "booking_hold");
    }

    @AfterAll
    void emptyTheTable() {
        jdbc.update("delete from booking_hold where booking_id in (select id from booking where event_id = ?)", EVENT);
        jdbc.update("delete from booking where event_id = ? or event_id::text like ?", EVENT, CONFIRMED_EVENTS);
        ReservationPostgres.analyze(schema, "booking");
    }

    /**
     * Sayfa her partition'ın {@code (customer_id, id)} indeksinden okunur; partition'lar kimlik sırasıyla dizili
     * olduğundan sonuç ayrıca sıralanmaz ({@code Sort} ya da {@code Merge Append} yok).
     */
    @Test
    void theFirstPageReadsTheCustomerIndexInOrder() {
        QueryPlan plan = generic(JdbcBookingRepository.LIST_FIRST);

        assertThat(plan.text())
                .as("%s", plan)
                .contains("Limit", "Append", "customer_id_id_idx", "Index Cond: (customer_id = $1)")
                .doesNotContain("Seq Scan", "Sort");
    }

    /** İmleç indeksin içinde aranır: önceki sayfalar okunup atılmaz (keyset sayfalama). */
    @Test
    void theNextPageStartsAtTheCursorInTheIndex() {
        QueryPlan plan = generic(JdbcBookingRepository.LIST_AFTER);

        assertThat(plan.text())
                .as("%s", plan)
                .contains("Index Cond: ((customer_id = $1) AND (id > $2))")
                .doesNotContain("Seq Scan", "Sort", "Filter");
    }

    /** Yeniden eskiye (ADR-0099): aynı indeks ve partition'lar sondan okunur; yeni indeks gerekmez. */
    @Test
    void theNewestFirstPagesReadTheSameIndexBackwards() {
        assertThat(generic(JdbcBookingRepository.LIST_NEWEST_FIRST).text())
                .contains("Limit", "Append", "Index Scan Backward", "Index Cond: (customer_id = $1)")
                .doesNotContain("Seq Scan", "Sort");
        assertThat(generic(JdbcBookingRepository.LIST_NEWEST_BEFORE).text())
                .contains("Index Scan Backward", "Index Cond: ((customer_id = $1) AND (id < $2))")
                .doesNotContain("Seq Scan", "Sort", "Filter");
    }

    /**
     * Süre aşımı taraması (#65): her partition'ın kısmi indeksinden ({@code booking_expiry_due_idx}, V9) bitiş
     * sırasıyla okunur, partition'lar birleştirilir ({@code Merge Append}); tablo taranmaz, ayrıca sıralanmaz.
     */
    @Test
    void theExpiryScanReadsThePartialIndexInOrder() {
        QueryPlan plan = generic(JdbcBookingRepository.FIND_DUE);

        assertThat(plan.text())
                .as("%s", plan)
                .contains("Limit", "Merge Append", "expires_at_idx", "Index Cond: (expires_at <= $1)")
                .doesNotContain("Seq Scan", "->  Sort");
    }

    /**
     * Göç V9 ({@link ExpiryDueIndexMigration}, #65): kısmi indeks üst tabloda geçerli ve her partition'da bağlı; açılışta
     * platformun göçlerden sonra açtığı partition'lar (gelecek aylar) indeksi {@code ATTACH} sırasında almış.
     */
    @Test
    void theExpiryIndexIsValidAndAttachedOnEveryPartition() {
        assertThat(jdbc.queryForObject(
                        "select indisvalid from pg_index where indexrelid = to_regclass(?)",
                        Boolean.class,
                        ExpiryDueIndexMigration.INDEX))
                .isTrue();
        assertThat(partitionsWithoutTheExpiryIndex()).isEmpty();
        assertThat(jdbc.queryForList(
                        "select inhrelid from pg_inherits where inhparent = 'booking'::regclass", Long.class))
                .as("bu ay ve ileriki aylar")
                .hasSizeGreaterThan(1);
        // Java göçü Spring bean'i: platformun ikinci Flyway'i yapılandırmayı kopyalar ama Java göçlerini almaz.
        assertThat(jdbc.queryForObject(
                        "select count(*) from platform_schema_history where description = ?",
                        Integer.class,
                        new ExpiryDueIndexMigration().getDescription()))
                .isZero();
        assertThat(jdbc.queryForObject("select type from flyway_schema_history where version = '9'", String.class))
                .isEqualTo("JDBC");
    }

    /**
     * Göç yeniden çalıştırılabilir: bağlanmış indeksler atlanır, hata yok, indeks yine geçerli. Bağlantı Flyway'inki:
     * DDL şemanın sahibiyle (uygulamanın rolü yazar, tablonun sahibi değil; ADR-0023).
     */
    @Test
    void theExpiryIndexMigrationCanRunAgain() throws Exception {
        Configuration configuration = flyway.getConfiguration();
        try (Connection connection = configuration.getDataSource().getConnection()) {
            connection.setSchema(schema);
            new ExpiryDueIndexMigration().migrate(new Context() {
                @Override
                public Configuration getConfiguration() {
                    return configuration;
                }

                @Override
                public Connection getConnection() {
                    return connection;
                }
            });
        }

        assertThat(partitionsWithoutTheExpiryIndex()).isEmpty();
    }

    private List<@Nullable String> partitionsWithoutTheExpiryIndex() {
        return partitionsWithout(ExpiryDueIndexMigration.INDEX);
    }

    private List<@Nullable String> partitionsWithout(String index) {
        return jdbc.queryForList("""
                select c.relname from pg_inherits p join pg_class c on c.oid = p.inhrelid
                where p.inhparent = 'booking'::regclass
                  and not exists (select 1 from pg_inherits i join pg_index x on x.indexrelid = i.inhrelid
                                  where i.inhparent = to_regclass(?) and x.indrelid = c.oid)""", String.class, index);
    }

    /**
     * Sağlayıcının iptali (ADR-0094): etkinliğin ya da kaynağın onaylı rezervasyonları dolu partition'ın kısmi indeksinden
     * ({@code booking_confirmed_event_idx}, {@code booking_confirmed_resource_idx}; V12) okunur; tablodaki 100 bin
     * {@code PENDING_PAYMENT} satır taranmaz. Gelecek ayların partition'ları boş ya da birkaç satırlıktır (başka testler
     * yarına rezervasyon yazar; ay sonunda o satırlar gelecek aydadır), onları taramak doğru plandır. Kimlik sırası
     * indeksten gelmez: bulunanlar (bir etkinliğin onaylı rezervasyonları) sıralanır, sayfalanır.
     */
    @Test
    void theConfirmedBookingsOfATargetAreReadFromThePartialIndex() {
        QueryPlan byEvent = generic(JdbcBookingRepository.FIND_CONFIRMED_BY_EVENT);
        QueryPlan byResource = generic(JdbcBookingRepository.FIND_CONFIRMED_BY_RESOURCE);

        assertThat(byEvent.text()).as("%s", byEvent).contains("Limit", "_event_id_idx", "Index Cond: (event_id = $1)");
        assertThat(byResource.text())
                .as("%s", byResource)
                .contains("Limit", "_resource_id_idx", "Index Cond: (resource_id = $1)");
        List<@Nullable String> filled = jdbc.queryForList("""
                select relname from pg_class where oid in (select tableoid from booking where event_id = ?)""", String.class, EVENT);
        assertThat(filled).isNotEmpty();
        for (QueryPlan plan : List.of(byEvent, byResource)) {
            assertThat(filled)
                    .as("dolu partition taranmaz: %s", plan)
                    .allMatch(partition -> plan.text().contains(" on " + partition + " "))
                    .noneMatch(partition -> plan.text().contains("Seq Scan on " + partition + " "));
        }
    }

    /** Göç V12 ({@link ConfirmedByTargetIndexMigration}): iki indeks de geçerli ve her partition'da bağlı. */
    @Test
    void theConfirmedIndexesAreValidAndAttachedOnEveryPartition() {
        for (String index :
                List.of(ConfirmedByTargetIndexMigration.EVENT_INDEX, ConfirmedByTargetIndexMigration.RESOURCE_INDEX)) {
            assertThat(jdbc.queryForObject(
                            "select indisvalid from pg_index where indexrelid = to_regclass(?)", Boolean.class, index))
                    .as(index)
                    .isTrue();
            assertThat(partitionsWithout(index)).as(index).isEmpty();
        }
        assertThat(jdbc.queryForObject("select type from flyway_schema_history where version = '12'", String.class))
                .isEqualTo("JDBC");
    }

    /**
     * Tutmanın rezervasyonu: kimlik koruma tablosunun birincil anahtarından, sonra yalnızca o kimliğin partition'ı.
     * Kimlik sorgu çalışırken belli olur; PostgreSQL öbür partition'ları çalıştırmadan budar ("never executed").
     */
    @Test
    void theBookingOfAHoldIsReadFromOnePartition() {
        UUID hold = jdbc.queryForObject("select hold_id from booking where event_id = ? limit 1", UUID.class, EVENT);
        int partitions = jdbc.queryForList(
                        "select inhrelid from pg_inherits where inhparent = 'booking'::regclass", Long.class)
                .size();

        String plan = String.join(
                "\n",
                jdbc.queryForList(
                        "explain (analyze, costs off, timing off, summary off) "
                                + JdbcBookingRepository.FIND_BY_HOLD.replace(":hold", "'" + hold + "'"),
                        String.class));

        // Boş partition'ların planı tarama (istatistik yok, satır yok); önemli olan çalıştırılmamaları.
        assertThat(plan).as(plan).contains("Index Scan using booking_hold_pkey", "_pkey on booking_");
        assertThat(plan.lines().filter(line -> line.contains("Seq Scan")))
                .as(plan)
                .allMatch(line -> line.contains("never executed"));
        assertThat(plan.split("never executed", -1)).as(plan).hasSize(partitions);
    }

    private QueryPlan generic(String namedSql) {
        return QueryPlan.generic(schema, NamedParameterUtils.parseSqlStatementIntoString(namedSql));
    }
}
