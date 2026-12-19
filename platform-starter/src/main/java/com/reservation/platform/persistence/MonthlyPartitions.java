package com.reservation.platform.persistence;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Aylık partition'ların bakımı (ADR-0052): UUIDv7 birincil anahtarıyla bölünmüş tablolara içinde bulunulan ay ve
 * önündeki birkaç ay için partition açar. Hangi tablo, kaç ay ileri: {@code reservation.persistence.partitions.tables}.
 *
 * <p>Ne zaman: göçlerden hemen sonra, uygulama trafik almadan önce ({@link PlatformMigrations}); sonra her gün bir
 * Quartz işiyle ({@link PartitionMaintenanceJob}), cluster'da tek kopyada. Default partition yoktur: açılmamış bir aya
 * yazmak hata verir, satır yanlış yere sessizce düşmez.
 *
 * <p>Partition'ın sınırı UUID'dir: UUIDv7'nin ilk 48 biti milisaniye cinsinden zamandır, kimlikler zamana göre sıralanır.
 * Ayın ilk anının en küçük UUIDv7'si ({@link #lowerBound}) o aydaki bütün kimliklerden küçük, önceki aydakilerin
 * hepsinden büyüktür. Partition'ın adı ayından: {@code booking_2027_01}.
 *
 * <p>Nasıl: önce bağımsız, boş bir tablo açılır, sonra üst tabloya bağlanır ({@code ATTACH PARTITION}). Doğrudan
 * {@code CREATE TABLE ... PARTITION OF} üst tabloda {@code ACCESS EXCLUSIVE} kilit ister ve o an bütün okumaları
 * bekletir; {@code ATTACH} yalnızca {@code SHARE UPDATE EXCLUSIVE} ister, okuma ve yazma sürer. Üst tablonun indeksleri
 * bağlanırken yeni partition'da kendiliğinden kurulur (boş tablo: anında).
 *
 * <p>Bağlantı şemanın sahibinin (Flyway'in bağlantısı, ADR-0023): uygulamanın rolü tablo açamaz. Yeni partition'a
 * uygulamanın yetkileri hazırlık betiğindeki varsayılan yetkilerden gelir.
 */
public final class MonthlyPartitions {

    private static final Logger LOG = LoggerFactory.getLogger(MonthlyPartitions.class);

    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]{0,49}");

    /** UUIDv7'nin sürüm (7) ve varyant (10) bitleri, rastgele kısım sıfır: o milisaniyenin en küçük kimliği. */
    private static final long VERSION_7 = 0x7000L;

    private static final long VARIANT = 0x8000_0000_0000_0000L;

    /**
     * Üst tablonun kilidini en çok bu kadar bekle. Uzun süren bir sorgu kilidi tutuyorsa bağlama beklemez, sonraki
     * turda yeniden dener; beklerken arkasındaki sorguları da bekletirdi.
     */
    static final Duration LOCK_TIMEOUT = Duration.ofSeconds(5);

    // Tablo, üst tablonun partition'ı mı (pg_inherits)?
    private static final String IS_PARTITION_OF = """
            select 1
              from pg_inherits i
              join pg_class c on c.oid = i.inhrelid
              join pg_class p on p.oid = i.inhparent
              join pg_namespace n on n.oid = c.relnamespace
             where n.nspname = ? and c.relname = ? and p.relname = ?""";

    private final DataSource owner;
    private final String schema;
    private final Map<String, Integer> monthsAhead;
    private final Clock clock;

    MonthlyPartitions(DataSource owner, String schema, Map<String, Integer> monthsAhead, Clock clock) {
        this.owner = owner;
        this.schema = identifier("reservation.persistence.schema", schema);
        monthsAhead.keySet().forEach(table -> identifier("reservation.persistence.partitions.tables", table));
        this.monthsAhead = Map.copyOf(monthsAhead);
        this.clock = clock;
    }

    /** Ayın ilk milisaniyesinin (UTC) en küçük UUIDv7'si. */
    public static UUID lowerBound(YearMonth month) {
        long millis = month.atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();
        return new UUID((millis << 16) | VERSION_7, VARIANT);
    }

    /** {@code booking} tablosunun Ocak 2027 partition'ı: {@code booking_2027_01}. */
    public static String partitionName(String table, YearMonth month) {
        return String.format(Locale.ROOT, "%s_%04d_%02d", table, month.getYear(), month.getMonthValue());
    }

    /** Eksik partition'ları açar; açtıklarının adlarını döner. Hepsi varsa hiçbir şey yapmaz. */
    public List<String> ensure() {
        YearMonth current = YearMonth.now(clock.withZone(ZoneOffset.UTC));
        List<String> created = new ArrayList<>();
        try (Connection connection = owner.getConnection()) {
            for (Map.Entry<String, Integer> table : monthsAhead.entrySet()) {
                for (int ahead = 0; ahead <= table.getValue(); ahead++) {
                    YearMonth month = current.plusMonths(ahead);
                    if (attach(connection, table.getKey(), month)) {
                        created.add(partitionName(table.getKey(), month));
                    }
                }
            }
        } catch (SQLException exception) {
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, exception);
        }
        if (!created.isEmpty()) {
            LOG.info("Partition açıldı: {}", created);
        }
        return created;
    }

    /**
     * Ayın partition'ı yoksa açar ve bağlar, tek işlemde. Varsa (ya da başka kopya o an açtıysa) dokunmaz.
     *
     * <p>DDL'de tablo adı parametre olamaz, metne yazılır. Şema ve tablo adları kurucuda {@link #IDENTIFIER}'a karşı
     * doğrulandı, partition adı ve sınırlar onlardan ve {@link YearMonth}'tan türer: dışarıdan gelen metin yok.
     */
    @SuppressWarnings("java:S2077")
    private boolean attach(Connection connection, String table, YearMonth month) throws SQLException {
        String partition = partitionName(table, month);
        if (isPartitionOf(connection, table, partition)) {
            return false;
        }
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            statement.execute("set local lock_timeout = '" + LOCK_TIMEOUT.toMillis() + "ms'");
            statement.execute("create table if not exists %s.%s (like %s.%s including defaults including constraints)"
                    .formatted(schema, partition, schema, table));
            if (isPartitionOf(connection, table, partition)) {
                connection.rollback();
                return false;
            }
            statement.execute("alter table %s.%s attach partition %s.%s for values from ('%s') to ('%s')"
                    .formatted(schema, table, schema, partition, lowerBound(month), lowerBound(month.plusMonths(1))));
            connection.commit();
            return true;
        } catch (SQLException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }

    private boolean isPartitionOf(Connection connection, String table, String partition) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(IS_PARTITION_OF)) {
            query.setString(1, schema);
            query.setString(2, partition);
            query.setString(3, table);
            try (ResultSet found = query.executeQuery()) {
                return found.next();
            }
        }
    }

    /**
     * Tablo ve şema adı SQL'e metin olarak girer (DDL parametre almaz): yalnızca küçük harf, rakam ve alt çizgi. Ad,
     * ayın eki ({@code _2027_01}) eklendiğinde de PostgreSQL'in 63 bayt sınırında kalmalı.
     */
    private static String identifier(String property, String name) {
        if (!IDENTIFIER.matcher(name).matches()) {
            throw new SystemException(PlatformErrorCodes.CONFIGURATION_INVALID, null, property, name);
        }
        return name;
    }
}
