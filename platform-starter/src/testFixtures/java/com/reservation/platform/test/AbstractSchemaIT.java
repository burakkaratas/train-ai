package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mfvanek.pg.connection.PgConnection;
import io.github.mfvanek.pg.connection.PgConnectionImpl;
import io.github.mfvanek.pg.core.checks.common.DatabaseCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.BtreeIndexesOnArrayColumnsCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.ColumnsWithJsonTypeCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.ColumnsWithMoneyTypeCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.ColumnsWithSerialTypesCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.ColumnsWithTimestampOrTimetzTypeCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.CyclicForeignKeysCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.DuplicatedForeignKeysCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.DuplicatedIndexesCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.ForeignKeysNotCoveredWithIndexCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.ForeignKeysWithNullValuesCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.ForeignKeysWithUnmatchedColumnTypeCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.IndexesWithBooleanCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.IndexesWithNullValuesCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.IndexesWithUnnecessaryWhereClauseCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.IntersectedForeignKeysCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.IntersectedIndexesCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.InvalidIndexesCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.NotValidConstraintsCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.PartitionedTablesWithoutPartitionsCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.PossibleObjectNameOverflowCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.PrimaryKeysWithSerialTypesCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.TablesWithoutPrimaryKeyCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.UniqueIndexesContainingAnotherUniqueKeyCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.UniqueIndexesWithNullableColumnsCheckOnHost;
import io.github.mfvanek.pg.core.checks.host.UnloggedTablesCheckOnHost;
import io.github.mfvanek.pg.model.context.PgContext;
import io.github.mfvanek.pg.model.dbobject.DbObject;
import io.github.mfvanek.pg.model.table.TableNameAware;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Şema denetimi (ADR-0052): bütün göçler çalıştıktan sonra servisin şemasında indeks ve kısıt hataları aranır. Veritabanı
 * olan her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class SchemaIT extends AbstractSchemaIT {}
 * }</pre>
 *
 * <p>Denetimleri <a href="https://github.com/mfvanek/pg-index-health">pg-index-health</a> yapar; hepsi statik
 * denetimdir: boş veritabanında, katalogdan çalışır. Çalışma anı denetimleri (kullanılmayan indeks, bloat) gerçek veri
 * ve istatistik ister; burada yok.
 *
 * <p>Seçilmeyenler bilerek dışarıda: açıklama ({@code COMMENT}) zorunluluğu, {@code varchar(n)} ve {@code char(n)}
 * yasağı, adlandırma kuralı, "başka tabloya bağlı olmayan tablo" (servisler arası yabancı anahtar yoktur, ADR-0022) ve
 * "doğal anahtar" (hata kataloğu ve idempotency anahtarı bilerek doğal anahtarlı).
 *
 * <p>Quartz'ın tabloları ({@code qrtz_*}, ADR-0044) ve Flyway'in geçmiş tabloları denetlenmez: şemaları onların.
 *
 * <p>Bir bulgu bilerek kalıyorsa servis onu {@link #accepted()} ile gerekçesiyle bildirir; gerekçesiz istisna yoktur.
 * Artık bulunmayan bir istisna da testi düşürür: liste eskimez.
 */
@SpringBootTest
public abstract class AbstractSchemaIT {

    @Autowired
    private DataSource dataSource;

    @Value("${reservation.persistence.schema}")
    private String schema;

    /**
     * Bilerek kalan bulgular: anahtar {@code <denetim> <nesne>}, nesne şema öneki olmadan (ör.
     * {@code foreign_keys_without_index sale_event_id_fkey}), değer gerekçe. Varsayılan boş.
     */
    protected Map<String, String> accepted() {
        return Map.of();
    }

    @TestFactory
    Stream<DynamicTest> theSchemaHasNoIndexOrConstraintProblems() {
        PgConnection connection = PgConnectionImpl.ofUrl(dataSource, ReservationPostgres.jdbcUrl());
        PgContext context = PgContext.of(schema);
        Map<String, String> accepted = accepted();
        Stream<DynamicTest> checks = checks().stream()
                .map(factory -> factory.apply(connection))
                .map(check -> {
                    String name = check.getName().toLowerCase(Locale.ROOT);
                    return DynamicTest.dynamicTest(name, () -> {
                        List<String> findings = check.check(context, this::isOurs).stream()
                                .map(object -> name + " " + object.getName())
                                .filter(finding -> !accepted.containsKey(finding))
                                .toList();
                        assertThat(findings).as(name).isEmpty();
                    });
                });
        Stream<DynamicTest> stale = Stream.of(DynamicTest.dynamicTest("accepted findings still exist", () -> {
            Set<String> found = new HashSet<>();
            for (Function<PgConnection, DatabaseCheckOnHost<? extends DbObject>> factory : checks()) {
                DatabaseCheckOnHost<? extends DbObject> check = factory.apply(connection);
                String name = check.getName().toLowerCase(Locale.ROOT);
                check.check(context, this::isOurs).forEach(object -> found.add(name + " " + object.getName()));
            }
            assertThat(found).as("eskimiş istisna").containsAll(accepted.keySet());
        }));
        return Stream.concat(checks, stale);
    }

    /** Servisin kendi tabloları: Quartz ve Flyway'in tabloları değil. */
    private boolean isOurs(DbObject object) {
        String qualified = object instanceof TableNameAware table ? table.getTableName() : object.getName();
        String table = qualified.substring(qualified.indexOf('.') + 1);
        return !table.startsWith("qrtz_") && !table.endsWith("_schema_history");
    }

    private static List<Function<PgConnection, DatabaseCheckOnHost<? extends DbObject>>> checks() {
        return List.of(
                // İndeksler
                InvalidIndexesCheckOnHost::new,
                DuplicatedIndexesCheckOnHost::new,
                IntersectedIndexesCheckOnHost::new,
                ForeignKeysNotCoveredWithIndexCheckOnHost::new,
                IndexesWithNullValuesCheckOnHost::new,
                IndexesWithUnnecessaryWhereClauseCheckOnHost::new,
                IndexesWithBooleanCheckOnHost::new,
                BtreeIndexesOnArrayColumnsCheckOnHost::new,
                UniqueIndexesWithNullableColumnsCheckOnHost::new,
                UniqueIndexesContainingAnotherUniqueKeyCheckOnHost::new,
                // Tablolar ve kısıtlar
                TablesWithoutPrimaryKeyCheckOnHost::new,
                NotValidConstraintsCheckOnHost::new,
                DuplicatedForeignKeysCheckOnHost::new,
                IntersectedForeignKeysCheckOnHost::new,
                ForeignKeysWithUnmatchedColumnTypeCheckOnHost::new,
                ForeignKeysWithNullValuesCheckOnHost::new,
                CyclicForeignKeysCheckOnHost::new,
                PartitionedTablesWithoutPartitionsCheckOnHost::new,
                UnloggedTablesCheckOnHost::new,
                PossibleObjectNameOverflowCheckOnHost::new,
                // Sütun tipleri
                PrimaryKeysWithSerialTypesCheckOnHost::new,
                ColumnsWithSerialTypesCheckOnHost::new,
                ColumnsWithTimestampOrTimetzTypeCheckOnHost::new,
                ColumnsWithJsonTypeCheckOnHost::new,
                ColumnsWithMoneyTypeCheckOnHost::new);
    }
}
