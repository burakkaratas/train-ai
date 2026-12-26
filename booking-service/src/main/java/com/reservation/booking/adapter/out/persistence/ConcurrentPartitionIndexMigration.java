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

/**
 * Bölünmüş {@code booking} tablosunda indeks, yazmayı kilitlemeden (ADR-0092): Java göçlerinin ortak yolu.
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
 * özeti ({@link #getChecksum()}) ifadelerin metninden, metin değişirse Flyway açılışta görür. Dilim testleri
 * ({@code @DataJpaTest}) bean'leri görmez: {@code SqlInspectionIT} göçleri açıkça içe alır.
 */
abstract class ConcurrentPartitionIndexMigration implements JavaMigration {

    /**
     * Bir indeks: üst tablodaki adı, partition'daki adının eki (PostgreSQL'in {@code ATTACH} sırasında verdiği adla aynı
     * kalıpta: {@code <partition>_<sütun>_idx}) ve sütunlarıyla koşulu ({@code (expires_at) where status = ...}).
     */
    record Index(String name, String partitionSuffix, String definition) {

        String parent() {
            return "create index if not exists " + name + " on only booking " + definition;
        }

        /** Partition'ın indeksi: ad ve partition metne sonra girer. */
        String partition() {
            return "create index concurrently %s on %s " + definition;
        }
    }

    private static final String PARTITIONS = """
            select c.relname from pg_inherits i join pg_class c on c.oid = i.inhrelid
            where i.inhparent = to_regclass('booking') order by c.relname""";
    private static final String INDEX_STATE = """
            select x.indisvalid, exists (select 1 from pg_inherits i
                                         where i.inhrelid = x.indexrelid and i.inhparent = to_regclass(?))
            from pg_index x where x.indexrelid = to_regclass(?)""";
    /** Partition adı DDL'e metin olarak girer (parametre olamaz): katalogdan gelir, yine de denetlenir. */
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]{0,48}");

    private final String version;
    private final String description;
    private final List<Index> indexes;

    ConcurrentPartitionIndexMigration(String version, String description, List<Index> indexes) {
        this.version = version;
        this.description = description;
        this.indexes = List.copyOf(indexes);
    }

    @Override
    public MigrationVersion getVersion() {
        return MigrationVersion.fromVersion(version);
    }

    @Override
    public String getDescription() {
        return description;
    }

    /** İfadelerin metninden; tek indeksli göçte V9'un ilk halinin özetiyle aynı. */
    @Override
    public Integer getChecksum() {
        StringBuilder text = new StringBuilder();
        for (Index index : indexes) {
            text.append(index.parent()).append(index.partition());
        }
        return text.toString().hashCode();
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
        List<String> partitions = partitions(connection);
        try (Statement statement = connection.createStatement()) {
            for (Index index : indexes) {
                statement.execute(index.parent());
                for (String partition : partitions) {
                    String name = partition + index.partitionSuffix();
                    IndexState state = state(connection, index.name(), name);
                    if (state == IndexState.INVALID) {
                        statement.execute("drop index concurrently " + name);
                    }
                    if (state != IndexState.ATTACHED) {
                        if (state != IndexState.VALID) {
                            statement.execute(index.partition().formatted(name, partition));
                        }
                        statement.execute("alter index " + index.name() + " attach partition " + name);
                    }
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

    private static IndexState state(Connection connection, String parent, String index) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(INDEX_STATE)) {
            query.setString(1, parent);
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
