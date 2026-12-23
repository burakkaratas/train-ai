package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Okuma modelinin kullanıcıları yalnızca işlerini yapabilir (ADR-0079); step-04.1'deki Redis ACL testinin karşılığı.
 * Spring'siz, doğrudan JDBC ile: kural sunucuda, uygulamada değil.
 *
 * <ul>
 *   <li>{@code default} yok: parolasız bağlantı reddedilir.
 *   <li>{@code reporting_owner}: şemanın sahibi; okuma modelinin veritabanında DDL, başka veritabanında değil.
 *   <li>{@code reporting_ingest}: yalnızca INSERT; okuyamaz, DDL yapamaz, silemez.
 *   <li>{@code reporting_ro}, {@code grafana_ro}: yalnızca SELECT, salt okur profil; ayar değiştiremez, sistem
 *       tablolarındaki kullanıcıları göremez; okunan satır sınırlı.
 * </ul>
 */
public abstract class AbstractClickHouseIsolationIT {

    static final String TABLE = ReservationClickHouse.DATABASE + ".isolation_probe";

    @BeforeAll
    static void createProbeTable() throws SQLException {
        try (Connection connection = ReservationClickHouse.connectToServer(ReservationClickHouse.OWNER);
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE IF NOT EXISTS " + ReservationClickHouse.DATABASE);
        }
        execute(ReservationClickHouse.OWNER, "DROP TABLE IF EXISTS " + TABLE);
        execute(ReservationClickHouse.OWNER, "CREATE TABLE " + TABLE + " (id UInt32) ENGINE = MergeTree ORDER BY id");
        execute(ReservationClickHouse.OWNER, "INSERT INTO " + TABLE + " VALUES (1), (2)");
    }

    /** JDBC v2 bağlanırken kimlik sormaz; kimlik ilk sorguda doğrulanır. */
    @Test
    void theDefaultUserDoesNotExist() {
        assertThatThrownBy(() -> selectOne("default", ""))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("Authentication failed");
    }

    @Test
    void aWrongPasswordIsRefused() {
        assertThatThrownBy(() -> selectOne(ReservationClickHouse.READER, "wrong"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("Authentication failed");
    }

    @Test
    void theIngestUserOnlyInserts() throws SQLException {
        execute(ReservationClickHouse.INGEST, "INSERT INTO " + TABLE + " VALUES (3)");

        assertDenied(ReservationClickHouse.INGEST, "SELECT count() FROM " + TABLE);
        assertDenied(
                ReservationClickHouse.INGEST,
                "CREATE TABLE " + TABLE + "_x (id UInt32) ENGINE = MergeTree ORDER BY id");
        assertDenied(ReservationClickHouse.INGEST, "ALTER TABLE " + TABLE + " DELETE WHERE 1");
        assertDenied(ReservationClickHouse.INGEST, "TRUNCATE TABLE " + TABLE);
        assertDenied(ReservationClickHouse.INGEST, "DROP TABLE " + TABLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {ReservationClickHouse.READER, ReservationClickHouse.GRAFANA})
    void readersOnlyRead(String reader) throws SQLException {
        assertThat(count(reader, "SELECT count() FROM " + TABLE)).isPositive();

        assertDenied(reader, "INSERT INTO " + TABLE + " VALUES (4)");
        assertDenied(reader, "CREATE TABLE " + TABLE + "_y (id UInt32) ENGINE = MergeTree ORDER BY id");
        assertDenied(reader, "ALTER TABLE " + TABLE + " DELETE WHERE 1");
        assertDenied(reader, "SELECT count() FROM system.users");
    }

    /** Salt okur profil (readonly=1): okuyucu sınırları sorguda gevşetemez. */
    @Test
    void aReaderCannotLiftItsLimits() {
        assertThatThrownBy(() -> count(ReservationClickHouse.READER, "SELECT 1 SETTINGS max_execution_time = 1000"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("readonly");
    }

    /** Okunan satır sınırı (max_rows_to_read): yüz milyonu aşan tarama yarıda kesilir. */
    @Test
    void aReaderCannotScanWithoutLimit() {
        assertThatThrownBy(() -> count(ReservationClickHouse.READER, "SELECT count() FROM numbers(200000000)"))
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("TOO_MANY_ROWS");
    }

    @Test
    void theOwnerDefinesOnlyTheReadModel() throws SQLException {
        execute(
                ReservationClickHouse.OWNER,
                "CREATE TABLE IF NOT EXISTS " + TABLE + "_z (id UInt32) ENGINE = MergeTree ORDER BY id");
        execute(ReservationClickHouse.OWNER, "DROP TABLE " + TABLE + "_z");

        assertDenied(ReservationClickHouse.OWNER, "CREATE DATABASE elsewhere");
        assertDenied(ReservationClickHouse.OWNER, "SELECT count() FROM system.users");
    }

    private static void assertDenied(String user, String sql) {
        assertThatThrownBy(() -> execute(user, sql))
                .as("%s: %s", user, sql)
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("ACCESS_DENIED");
    }

    private static void selectOne(String user, String password) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(user, password);
                Statement statement = connection.createStatement()) {
            statement.execute("SELECT 1");
        }
    }

    private static void execute(String user, String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(user);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static long count(String user, String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(user);
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        }
    }
}
