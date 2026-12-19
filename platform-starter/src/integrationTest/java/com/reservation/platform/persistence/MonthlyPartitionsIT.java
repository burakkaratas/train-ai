package com.reservation.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.SystemException;
import com.reservation.platform.test.ReservationPostgres;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;

/**
 * Partition bakımı gerçek PostgreSQL'de (ADR-0052), Spring olmadan: şemanın sahibi bir deneme tablosunu UUID'ye göre
 * bölünmüş açar, {@link MonthlyPartitions} ayları ekler. Servisteki kullanımı booking'in {@code BookingPartitionIT}'i
 * denetler; burada sınırlar, tekrar çalıştırma ve kilit beklemesi.
 */
class MonthlyPartitionsIT {

    private static final String SCHEMA = "booking";

    private static final String TABLE = "partition_probe";

    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);

    private final PGSimpleDataSource owner = new PGSimpleDataSource();

    @BeforeEach
    void createTheTable() throws SQLException {
        owner.setURL(ReservationPostgres.jdbcUrl());
        owner.setUser(SCHEMA + "_owner");
        owner.setPassword(ReservationPostgres.ownerPassword(SCHEMA));
        execute("create table booking.partition_probe (id uuid primary key, note text) partition by range (id)");
    }

    @AfterEach
    void dropTheTable() throws SQLException {
        execute("drop table booking.partition_probe");
    }

    @Test
    void theCurrentMonthAndTheMonthsAheadArePartitionsWithUuidBounds() throws SQLException {
        List<String> created = partitions(DECEMBER, 2).ensure();

        assertThat(created)
                .containsExactly("partition_probe_2026_12", "partition_probe_2027_01", "partition_probe_2027_02");
        assertThat(bounds())
                .containsExactly(
                        bound("partition_probe_2026_12", DECEMBER),
                        bound("partition_probe_2027_01", DECEMBER.plusMonths(1)),
                        bound("partition_probe_2027_02", DECEMBER.plusMonths(2)));
    }

    @Test
    void aSecondRunOpensOnlyTheNewMonth() {
        partitions(DECEMBER, 2).ensure();

        assertThat(partitions(DECEMBER, 2).ensure()).isEmpty();
        assertThat(partitions(DECEMBER.plusMonths(1), 2).ensure()).containsExactly("partition_probe_2027_03");
    }

    @Test
    void rowsGoToTheirMonthAndAMonthWithoutAPartitionIsRejected() throws SQLException {
        partitions(DECEMBER, 1).ensure();
        UUID lastOfJanuary = new UUID(
                MonthlyPartitions.lowerBound(DECEMBER.plusMonths(2)).getMostSignificantBits() - 0x1_0000L,
                0xBFFF_FFFF_FFFF_FFFFL);

        execute("insert into booking.partition_probe values ('" + lastOfJanuary + "', 'ocak')");

        assertThat(query("select tableoid::regclass::text from booking.partition_probe"))
                .containsExactly("partition_probe_2027_01");
        UUID february = MonthlyPartitions.lowerBound(DECEMBER.plusMonths(2));
        assertThatThrownBy(() -> execute("insert into booking.partition_probe values ('" + february + "', 'şubat')"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("no partition of relation \"partition_probe\" found for row");
    }

    /**
     * Üst tablo başka bir işlemde kilitliyken bağlama sınırlı bekler ({@link MonthlyPartitions#LOCK_TIMEOUT}), sonra
     * vazgeçer; açılan boş tablo da geri alınır. Sonraki tur yeniden dener.
     */
    @Test
    void aLockedParentIsLeftForTheNextRun() throws SQLException {
        Instant started;
        try (Connection holder = owner.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.execute("lock table booking.partition_probe in access exclusive mode");
            }
            started = Instant.now();

            assertThatThrownBy(() -> partitions(DECEMBER, 0).ensure())
                    .isInstanceOf(SystemException.class)
                    .rootCause()
                    .hasMessageContaining("canceling statement due to lock timeout");
            holder.rollback();
        }

        assertThat(Duration.between(started, Instant.now())).isGreaterThanOrEqualTo(MonthlyPartitions.LOCK_TIMEOUT);
        assertThat(query("select relname from pg_class where relkind = 'r' and relname like 'partition_probe_%'"))
                .isEmpty();
        assertThat(partitions(DECEMBER, 0).ensure()).containsExactly("partition_probe_2026_12");
    }

    private MonthlyPartitions partitions(YearMonth month, int monthsAhead) {
        Instant midMonth = month.atDay(15).atStartOfDay().toInstant(ZoneOffset.UTC);
        return new MonthlyPartitions(owner, SCHEMA, Map.of(TABLE, monthsAhead), Clock.fixed(midMonth, ZoneOffset.UTC));
    }

    private static String bound(String partition, YearMonth month) {
        return partition + " FOR VALUES FROM ('" + MonthlyPartitions.lowerBound(month) + "') TO ('"
                + MonthlyPartitions.lowerBound(month.plusMonths(1)) + "')";
    }

    private List<String> bounds() throws SQLException {
        return query("""
                select c.relname || ' ' || pg_get_expr(c.relpartbound, c.oid)
                  from pg_inherits i join pg_class c on c.oid = i.inhrelid
                 where i.inhparent = 'booking.partition_probe'::regclass
                 order by c.relname""");
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = owner.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private List<String> query(String sql) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection connection = owner.getConnection();
                Statement statement = connection.createStatement();
                var result = statement.executeQuery(sql)) {
            while (result.next()) {
                rows.add(result.getString(1));
            }
        }
        return rows;
    }
}
