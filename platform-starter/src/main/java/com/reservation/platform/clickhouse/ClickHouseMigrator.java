package com.reservation.platform.clickhouse;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;

/**
 * Okuma modelinin göç çalıştırıcısı (ADR-0080). Açılışta, şemanın sahibinin kimliğiyle:
 *
 * <ol>
 *   <li>Veritabanı yoksa açılır ({@code CREATE DATABASE IF NOT EXISTS}, veritabanısız bağlantıyla).
 *   <li>Geçmiş tablosu ({@value #HISTORY}) yoksa açılır. Her göç iki satır yazar: başladı ve bitti. Satır güncellenmez
 *       (ClickHouse'ta güncelleme bir mutasyon); bir sürümün durumu en son satırıdır.
 *   <li>Bitmiş her göç dosyada aynı olmalı (özet), dosyası silinmemiş olmalı; yeni bir göç bitmiş bir göçten eski olamaz.
 *       Biri tutmazsa açılış durur ({@code PLT-SYS-0006}).
 *   <li>Bitmemiş göçler sırayla koşar. Başlamış ama bitmemiş göç (önceki açılış yarıda kaldı) baştan koşar; özeti
 *       değişmiş olabilir, düzeltme odur. İfadeler bu yüzden yeniden koşulabilir ({@link ClickHouseMigration}).
 * </ol>
 *
 * <p>Kilit yok: iki kopya aynı anda açılırsa ikisi de aynı göçü koşar. İfadeler yeniden koşulabilir olduğu için sonuç
 * aynı; geçmişte o sürümün satırları iki kez yazılır.
 */
public final class ClickHouseMigrator implements InitializingBean {

    static final String HISTORY = "schema_migrations";

    private static final Logger LOG = LoggerFactory.getLogger(ClickHouseMigrator.class);
    private static final String STARTED = "started";
    private static final String FINISHED = "finished";

    private final String serverUrl;
    private final String database;
    private final Properties credentials;
    private final List<ClickHouseMigration> migrations;

    public ClickHouseMigrator(ClickHouseProperties properties, List<ClickHouseMigration> migrations) {
        this.serverUrl = stripTrailingSlash(Objects.requireNonNull(properties.url(), "reservation.clickhouse.url"));
        this.database = properties.database();
        this.credentials = new Properties();
        credentials.setProperty("user", properties.owner().user());
        credentials.setProperty(
                "password", Objects.requireNonNullElse(properties.owner().password(), ""));
        this.migrations = List.copyOf(migrations);
    }

    @Override
    public void afterPropertiesSet() {
        migrate();
    }

    /**
     * Bitmemiş göçleri uygular.
     *
     * @return uygulanan göç sayısı
     * @throws SystemException {@code PLT-SYS-0006}: uygulanmış göç değişmiş, silinmiş ya da sıra bozuk; {@code
     *     PLT-SYS-0007}: ClickHouse bir ifadeyi reddetti ya da ulaşılamıyor
     */
    public int migrate() {
        execute(serverUrl, "CREATE DATABASE IF NOT EXISTS " + database);
        try (Connection connection = DriverManager.getConnection(serverUrl + "/" + database, credentials)) {
            run(connection, """
                    CREATE TABLE IF NOT EXISTS %s (
                        version UInt32,
                        description String,
                        checksum String,
                        state Enum8('%s' = 1, '%s' = 2),
                        at DateTime64(3, 'UTC')
                    ) ENGINE = MergeTree ORDER BY (version, at)""".formatted(HISTORY, STARTED, FINISHED));
            Map<Integer, Applied> applied = applied(connection);
            List<ClickHouseMigration> pending = pending(applied);
            for (ClickHouseMigration migration : pending) {
                apply(connection, migration, applied.containsKey(migration.version()));
            }
            LOG.atInfo()
                    .addKeyValue("db.namespace", database)
                    .addKeyValue("migration.version", current(applied, pending))
                    .addKeyValue("migration.applied", pending.size())
                    .log("ClickHouse schema is up to date");
            return pending.size();
        } catch (SQLException e) {
            throw new SystemException(PlatformErrorCodes.CLICKHOUSE_MIGRATION_FAILED, e, database);
        }
    }

    private Map<Integer, Applied> applied(Connection connection) throws SQLException {
        Map<Integer, Applied> applied = new LinkedHashMap<>();
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("""
                        SELECT version, argMax(state, (at, state)), argMax(checksum, (at, state))
                        FROM %s GROUP BY version ORDER BY version""".formatted(HISTORY))) {
            while (rows.next()) {
                applied.put(rows.getInt(1), new Applied(FINISHED.equals(rows.getString(2)), rows.getString(3)));
            }
        }
        return applied;
    }

    private List<ClickHouseMigration> pending(Map<Integer, Applied> applied) {
        Map<Integer, ClickHouseMigration> files = new LinkedHashMap<>();
        migrations.forEach(migration -> files.put(migration.version(), migration));
        int newestFinished = 0;
        for (Map.Entry<Integer, Applied> entry : applied.entrySet()) {
            if (!entry.getValue().finished()) {
                continue;
            }
            ClickHouseMigration file = files.get(entry.getKey());
            if (file == null) {
                throw ClickHouseMigration.invalid("V" + entry.getKey(), "applied migration is missing");
            }
            if (!file.checksum().equals(entry.getValue().checksum())) {
                throw ClickHouseMigration.invalid(file.file(), "applied migration changed");
            }
            newestFinished = Math.max(newestFinished, entry.getKey());
        }
        int newest = newestFinished;
        List<ClickHouseMigration> pending = migrations.stream()
                .filter(migration -> !isFinished(applied.get(migration.version())))
                .toList();
        for (ClickHouseMigration migration : pending) {
            if (migration.version() < newest) {
                throw ClickHouseMigration.invalid(migration.file(), "older than applied V" + newest);
            }
        }
        return pending;
    }

    private void apply(Connection connection, ClickHouseMigration migration, boolean again) throws SQLException {
        if (again) {
            LOG.atWarn()
                    .addKeyValue("migration.version", migration.version())
                    .log("ClickHouse migration did not finish before, running it again");
        }
        long start = System.nanoTime();
        record(connection, migration, STARTED);
        for (String statement : migration.statements()) {
            try {
                run(connection, statement);
            } catch (SQLException e) {
                throw new SystemException(PlatformErrorCodes.CLICKHOUSE_MIGRATION_FAILED, e, migration.file());
            }
        }
        record(connection, migration, FINISHED);
        LOG.atInfo()
                .addKeyValue("migration.version", migration.version())
                .addKeyValue("migration.description", migration.description())
                .addKeyValue("migration.millis", (System.nanoTime() - start) / 1_000_000)
                .log("ClickHouse migration applied");
    }

    private static void record(Connection connection, ClickHouseMigration migration, String state) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("INSERT INTO " + HISTORY
                + " (version, description, checksum, state, at) VALUES (?, ?, ?, ?, now64(3))")) {
            insert.setInt(1, migration.version());
            insert.setString(2, migration.description());
            insert.setString(3, migration.checksum());
            insert.setString(4, state);
            insert.executeUpdate();
        }
    }

    private void execute(String url, String sql) {
        try (Connection connection = DriverManager.getConnection(url, credentials)) {
            run(connection, sql);
        } catch (SQLException e) {
            throw new SystemException(PlatformErrorCodes.CLICKHOUSE_MIGRATION_FAILED, e, database);
        }
    }

    private static void run(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private static int current(Map<Integer, Applied> applied, List<ClickHouseMigration> pending) {
        int newestApplied =
                applied.keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
        return pending.isEmpty()
                ? newestApplied
                : Math.max(newestApplied, pending.getLast().version());
    }

    private static boolean isFinished(@Nullable Applied applied) {
        return applied != null && applied.finished();
    }

    /** Veritabanlı adres: {@code reservation.clickhouse.url} + {@code /} + veritabanı. */
    static String databaseUrl(ClickHouseProperties properties) {
        return stripTrailingSlash(Objects.requireNonNull(properties.url(), "reservation.clickhouse.url")) + "/"
                + properties.database();
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private record Applied(boolean finished, String checksum) {}
}
