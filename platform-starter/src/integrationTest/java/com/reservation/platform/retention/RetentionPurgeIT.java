package com.reservation.platform.retention;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationPostgres;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Silmenin sınırı ve partileri gerçek PostgreSQL'de (ADR-0109); servislerin kuralları kendi IT'lerinde. */
class RetentionPurgeIT {

    private static final RetentionRule RULE = new RetentionRule("thing", RetentionPeriod.BUSINESS_RECORD, """
            delete from thing where id in (
                select id from thing where id < :idBefore and updated_at < :before order by id limit :batch)""");

    @Test
    void onlyRecordsLastChangedBeforeTheCutoffAreDeletedInBatches() {
        try (var postgres = new PostgreSQLContainer(ReservationPostgres.IMAGE)) {
            postgres.start();
            var jdbc = JdbcClient.create(
                    new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
            jdbc.sql("create table thing (id uuid primary key, name text, updated_at timestamptz not null)")
                    .update();
            // Üç partiye bölünecek kadar eski kayıt; kimlikleri 2026'nın son anından.
            jdbc.sql("""
                            insert into thing
                            select uuidv7('2026-12-31 20:59:59+00'::timestamptz - now()), 'eski', '2026-12-31 20:59:59+00'
                              from generate_series(1, 2500)""").update();
            jdbc.sql("""
                            insert into thing values
                                (uuidv7('2026-06-01 00:00:00+00'::timestamptz - now()), 'sonradan değişti', '2027-02-01 00:00:00+00'),
                                (uuidv7('2026-12-31 21:00:00+00'::timestamptz - now()), 'yeni yıl', '2026-12-31 21:00:00+00')""").update();

            assertThat(purgeAt(jdbc, "2036-12-31T20:59:59Z")).isZero();
            assertThat(purgeAt(jdbc, "2036-12-31T21:00:00Z")).isEqualTo(2500);
            assertThat(jdbc.sql("select name from thing order by name")
                            .query(String.class)
                            .list())
                    .containsExactlyInAnyOrder("sonradan değişti", "yeni yıl");
            assertThat(purgeAt(jdbc, "2037-12-31T21:00:00Z")).isEqualTo(2);
        }
    }

    private static int purgeAt(JdbcClient jdbc, String now) {
        return new RetentionPurge(
                        jdbc,
                        new RetentionProperties(true, 10, 3, LocalTime.NOON),
                        List.of(RULE),
                        Clock.fixed(Instant.parse(now), ZoneOffset.UTC))
                .purge();
    }
}
