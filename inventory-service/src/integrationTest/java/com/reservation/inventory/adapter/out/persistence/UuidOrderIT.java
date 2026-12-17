package com.reservation.inventory.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.domain.UuidV7;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Java ile PostgreSQL UUID'leri aynı sırayla mı diziyor (ADR-0025)? Sayfalama kimlik sırasıyla yapılır
 * ({@code ORDER BY id}); bellek içi sahte depo ({@code InMemoryEventRepository}) aynı sırayı Java'da
 * ({@link UUID#compareTo}) kurar. İki sıra farklıysa birim testi ile gerçek uygulama farklı sayfalar döner.
 *
 * <p>{@link UUID#compareTo} iki yarıyı işaretli (signed) {@code long} olarak karşılaştırır; PostgreSQL ise 16 baytı
 * işaretsiz, soldan sağa. İşaret biti 1 olan bir yarı Java'da "küçük", PostgreSQL'de "büyük" sayılır. Uygulamanın
 * kimlikleri UUID v7: üst yarının işaret biti zamanın en üst bitidir (6429 yılına kadar 0), alt yarınınki variant
 * bitidir (hep 1). Her iki yarıda da işaret hep aynı olduğundan iki sıra birebir aynıdır, aynı milisaniyede bile.
 * Rastgele UUID v4'te (Keycloak'taki kullanıcı kimlikleri) işaret biti rastgeledir ve sıralar ayrılır.
 */
@DataJpaTest
class UuidOrderIT {

    private static final long NOW = 1_797_000_000_000L; // 2026-12

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void javaAndPostgresOrderUuidV7Alike() {
        // Aynı milisaniyede 2000 kimlik (sıra yalnızca rastgele kısımla belirlenir) ve 1000 farklı milisaniye.
        List<UUID> ids = Stream.concat(
                        IntStream.range(0, 2000).mapToObj(i -> UuidV7.generate(NOW)),
                        IntStream.range(0, 1000).mapToObj(i -> UuidV7.generate(NOW + i)))
                .toList();

        assertThat(orderedByPostgres(ids)).isEqualTo(ids.stream().sorted().toList());
    }

    @Test
    void javaAndPostgresOrderRandomUuidsDifferently() {
        List<UUID> ids =
                IntStream.range(0, 1000).mapToObj(i -> UUID.randomUUID()).toList();

        List<UUID> postgres = orderedByPostgres(ids);

        assertThat(postgres).isNotEqualTo(ids.stream().sorted().toList());
        assertThat(postgres).isEqualTo(ids.stream().sorted(UNSIGNED).toList());
    }

    /** PostgreSQL'in sırası: bitler işaretsiz, önce üst yarı. */
    private static final Comparator<UUID> UNSIGNED = Comparator.comparing(
                    UUID::getMostSignificantBits, Long::compareUnsigned)
            .thenComparing(UUID::getLeastSignificantBits, Long::compareUnsigned);

    /** Tablo gerekmez: kimlikler bir dizi parametresi olarak gider, PostgreSQL sıralayıp geri verir. */
    private List<UUID> orderedByPostgres(List<UUID> ids) {
        return jdbc.query(
                "select id from unnest(?) as t(id) order by id",
                statement -> statement.setArray(1, statement.getConnection().createArrayOf("uuid", ids.toArray())),
                (row, index) -> row.getObject(1, UUID.class));
    }
}
