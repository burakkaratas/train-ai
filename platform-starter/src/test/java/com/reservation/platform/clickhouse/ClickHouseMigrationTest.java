package com.reservation.platform.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ClickHouseMigrationTest {

    @Test
    void theFileNameGivesTheVersionAndTheDescription() {
        ClickHouseMigration migration = ClickHouseMigration.parse(
                "V12__booking_events.sql", "CREATE TABLE IF NOT EXISTS t (id UInt8) ENGINE = Memory;");

        assertThat(migration.version()).isEqualTo(12);
        assertThat(migration.description()).isEqualTo("booking events");
        assertThat(migration.file()).isEqualTo("V12__booking_events.sql");
    }

    @Test
    void statementsEndWithASemicolonAtTheEndOfALineAndCommentLinesAreDropped() {
        ClickHouseMigration migration = ClickHouseMigration.parse("V1__x.sql", """
                -- iki tablo; yorum bölünmez
                CREATE TABLE IF NOT EXISTS a (
                    note String DEFAULT 'a;b'
                ) ENGINE = Memory;
                CREATE TABLE IF NOT EXISTS b (id UInt8) ENGINE = Memory;   \s
                """);

        assertThat(migration.statements())
                .containsExactly(
                        "CREATE TABLE IF NOT EXISTS a (\n    note String DEFAULT 'a;b'\n) ENGINE = Memory",
                        "CREATE TABLE IF NOT EXISTS b (id UInt8) ENGINE = Memory");
    }

    @Test
    void theChecksumDoesNotDependOnLineEndings() {
        String unix = "CREATE TABLE IF NOT EXISTS a (id UInt8) ENGINE = Memory;\n";

        assertThat(ClickHouseMigration.parse("V1__x.sql", unix.replace("\n", "\r\n"))
                        .checksum())
                .isEqualTo(ClickHouseMigration.parse("V1__x.sql", unix).checksum())
                .hasSize(64);
        assertThat(ClickHouseMigration.parse("V1__x.sql", "-- değişti\n" + unix).checksum())
                .isNotEqualTo(ClickHouseMigration.parse("V1__x.sql", unix).checksum());
    }

    @ParameterizedTest
    @ValueSource(strings = {"V1_x.sql", "v1__x.sql", "V0__x.sql", "V01__x.sql", "V1__x.SQL", "V1__x-y.sql", "R__x.sql"})
    void aFileNameOutsideTheRuleIsRefused(String file) {
        assertInvalid(file, "CREATE TABLE IF NOT EXISTS a (id UInt8) ENGINE = Memory;", "name is not");
    }

    @Test
    void aFileWithoutAStatementIsRefused() {
        assertInvalid("V1__x.sql", "-- yalnızca yorum\n", "no statement");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "CREATE TABLE a (id UInt8) ENGINE = Memory",
                "create materialized view v to a as select 1",
                "DROP TABLE a",
                "CREATE IF NOT EXISTS a (id UInt8) ENGINE = Memory",
                "DROP IF EXISTS a",
                "CREATE TABLE a (`if` UInt8) ENGINE = Memory COMMENT 'IF NOT EXISTS'",
                "DROP TABLE a_1 IF EXISTS b",
                "ALTER TABLE a ADD COLUMN b UInt8",
                "ALTER TABLE a DROP COLUMN b",
                "ALTER TABLE a ADD COLUMN IF NOT EXISTS b UInt8, ADD INDEX i b TYPE minmax",
                "RENAME TABLE a TO b",
                "EXCHANGE TABLES a AND b",
                "INSERT INTO a VALUES (1)"
            })
    void aStatementThatCannotRunAgainIsRefused(String statement) {
        assertInvalid("V1__x.sql", statement + ";", "statement cannot run again");
    }

    /** Hata ifadenin ilk satırını söyler: hangi ifadenin düzeltileceği dosyada bulunur. */
    @Test
    void theRefusalNamesTheFirstLineOfTheStatement() {
        assertThatThrownBy(() ->
                        ClickHouseMigration.parse("V3__x.sql", "ALTER TABLE booking_events\n    ADD COLUMN b UInt8;"))
                .isInstanceOfSatisfying(
                        SystemException.class,
                        exception -> assertThat(exception.args())
                                .containsExactly(
                                        "V3__x.sql", "statement cannot run again: ALTER TABLE booking_events"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "CREATE TABLE IF NOT EXISTS a (id UInt8) ENGINE = Memory",
                "create materialized view if not exists v to a as select 1",
                "CREATE OR REPLACE VIEW v AS SELECT 1",
                "CREATE DATABASE IF NOT EXISTS reporting",
                "DROP VIEW IF EXISTS v",
                "ALTER TABLE a ADD COLUMN IF NOT EXISTS b UInt8, DROP COLUMN IF EXISTS c",
                "ALTER TABLE a MODIFY TTL day + INTERVAL 1 YEAR",
                "TRUNCATE TABLE IF EXISTS a",
                "SYSTEM REFRESH VIEW v"
            })
    void aStatementThatCanRunAgainIsAccepted(String statement) {
        assertThat(ClickHouseMigration.parse("V1__x.sql", statement + ";").statements())
                .containsExactly(statement);
    }

    private static void assertInvalid(String file, String content, String reason) {
        assertThatThrownBy(() -> ClickHouseMigration.parse(file, content))
                .isInstanceOfSatisfying(SystemException.class, exception -> {
                    assertThat(exception.code()).isEqualTo(PlatformErrorCodes.CLICKHOUSE_MIGRATION_INVALID);
                    assertThat(exception.args().getFirst()).isEqualTo(file);
                    assertThat(String.valueOf(exception.args().get(1))).startsWith(reason);
                });
    }
}
