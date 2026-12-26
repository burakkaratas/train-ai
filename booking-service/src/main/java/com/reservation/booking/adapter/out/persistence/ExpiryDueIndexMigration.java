package com.reservation.booking.adapter.out.persistence;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.api.migration.Context;
import org.flywaydb.core.api.migration.JavaMigration;
import org.springframework.stereotype.Component;

/**
 * Göç V9 (#65, ADR-0092): süre aşımı taramasının kısmi indeksi, yazmayı kilitlemeden. Tarama her turda ödeme bekleyen ve
 * tutmasının bitişi geçmiş rezervasyonları bitiş sırasıyla okur ({@link JdbcBookingRepository#FIND_DUE}); indeks
 * yalnızca ödeme bekleyenleri tutar, rezervasyonların çoğu kısa sürede kapandığı için tabloyla büyümez.
 *
 * <p>Neden SQL değil: {@code booking} bölünmüş tablo (V4) ve bölünmüş tabloda {@code CREATE INDEX CONCURRENTLY} yok;
 * düz {@code CREATE INDEX} her partition'da indeks bitene kadar yazmayı durdurur (ArchUnit
 * {@code migrationsBuildIndexesWithoutLocking}, ADR-0052). Yol PostgreSQL'in belgelediği üç adım: üst tabloda
 * {@code ON ONLY} (yalnızca katalog, geçersiz başlar), her partition'da {@code CONCURRENTLY}, sonra
 * {@code ATTACH PARTITION}; son partition bağlanınca üstteki indeks geçerli olur. Partition'ların adı aya göre
 * (platformun {@code MonthlyPartitions}'ı açar) ve {@code CONCURRENTLY} bir işlemin, dolayısıyla PL/pgSQL bloğunun içinde
 * çalışamaz: partition listesi ancak burada, işlem dışında okunur. Sonradan açılan partition'lar indeksi
 * {@code ATTACH} sırasında kendiliğinden alır.
 *
 * <p>Yarıda kalan {@code CONCURRENTLY} geçersiz (INVALID) bir indeks bırakır; yeniden çalışınca o silinip baştan kurulur,
 * bağlanmış olan atlanır: göç yeniden çalıştırılabilir. Spring Boot {@link JavaMigration} bean'lerini Flyway'e verir;
 * özeti ({@link #getChecksum()}) ifadelerin metninden, metin değişirse Flyway açılışta görür.
 */
@Component
public final class ExpiryDueIndexMigration implements JavaMigration {

    static final String INDEX = "booking_expiry_due_idx";
    static final String PARENT =
            "create index if not exists " + INDEX + " on only booking (expires_at) where status = 'PENDING_PAYMENT'";
    /** Partition'ın indeksi; ad PostgreSQL'in {@code ATTACH} sırasında verdiği adla aynı kalıpta. */
    static final String PARTITION = "create index concurrently %s on %s (expires_at) where status = 'PENDING_PAYMENT'";

    private static final String PARTITIONS = """
            select c.relname from pg_inherits i join pg_class c on c.oid = i.inhrelid
            where i.inhparent = to_regclass('booking') order by c.relname""";
    private static final String INDEX_STATE = """
            select x.indisvalid, exists (select 1 from pg_inherits i
                                         where i.inhrelid = x.indexrelid and i.inhparent = to_regclass(?))
            from pg_index x where x.indexrelid = to_regclass(?)""";
    /** Partition adı DDL'e metin olarak girer (parametre olamaz): katalogdan gelir, yine de denetlenir. */
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]{0,48}");

    @Override
    public MigrationVersion getVersion() {
        return MigrationVersion.fromVersion("9");
    }

    @Override
    public String getDescription() {
        return "booking expiry due";
    }

    @Override
    public Integer getChecksum() {
        return (PARENT + PARTITION).hashCode();
    }

    /** {@code CONCURRENTLY} işlemin içinde çalışamaz. */
    @Override
    public boolean canExecuteInTransaction() {
        return false;
    }

    @Override
    @SuppressWarnings("java:S2077")
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        try (Statement statement = connection.createStatement()) {
            statement.execute(PARENT);
            for (String partition : partitions(connection)) {
                String index = partition + "_expires_at_idx";
                IndexState state = state(connection, index);
                if (state == IndexState.INVALID) {
                    statement.execute("drop index concurrently " + index);
                }
                if (state != IndexState.ATTACHED) {
                    if (state != IndexState.VALID) {
                        statement.execute(PARTITION.formatted(index, partition));
                    }
                    statement.execute("alter index " + INDEX + " attach partition " + index);
                }
            }
        }
    }

    private enum IndexState {
        MISSING,
        INVALID,
        VALID,
        ATTACHED
    }

    private static List<String> partitions(Connection connection) throws SQLException {
        List<String> partitions = new ArrayList<>();
        try (Statement query = connection.createStatement();
                ResultSet rows = query.executeQuery(PARTITIONS)) {
            while (rows.next()) {
                String name = rows.getString(1);
                if (!IDENTIFIER.matcher(name).matches()) {
                    throw new SystemException(PlatformErrorCodes.UNEXPECTED, null, name);
                }
                partitions.add(name);
            }
        }
        return partitions;
    }

    private static IndexState state(Connection connection, String index) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(INDEX_STATE)) {
            query.setString(1, INDEX);
            query.setString(2, index);
            try (ResultSet row = query.executeQuery()) {
                if (!row.next()) {
                    return IndexState.MISSING;
                }
                if (row.getBoolean(2)) {
                    return IndexState.ATTACHED;
                }
                return row.getBoolean(1) ? IndexState.VALID : IndexState.INVALID;
            }
        }
    }
}
