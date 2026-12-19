package com.reservation.platform.error.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.test.ReservationPostgres;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Hata kataloğunun tablosu (ADR-0026) gerçek PostgreSQL'de, Spring olmadan. Tabloyu platformun migration dosyası
 * şemanın sahibiyle açar; {@link JdbcErrorMessageStore} servisteki gibi uygulamanın rolüyle okur ve yazar. Önbellek ve
 * yönetici API'siyle birlikte kullanımı servislerin {@code ErrorMessageOverrideIT}'si denetler.
 */
class JdbcErrorMessageStoreIT {

    private static final String SCHEMA = "notification";

    private static final String MIGRATION =
            "/com/reservation/platform/persistence/migration/V1__create_error_message.sql";

    private static final UUID ADA = UUID.fromString("0193f000-0000-7000-8000-00000000000a");

    private static final UUID LINUS = UUID.fromString("0193f000-0000-7000-8000-00000000000b");

    private final PGSimpleDataSource owner = dataSource(SCHEMA + "_owner", ReservationPostgres.ownerPassword(SCHEMA));
    private final JdbcErrorMessageStore store =
            new JdbcErrorMessageStore(JdbcClient.create(dataSource(SCHEMA, ReservationPostgres.password(SCHEMA))));

    @BeforeEach
    void createTheTable() throws SQLException, IOException {
        try (InputStream migration = Objects.requireNonNull(getClass().getResourceAsStream(MIGRATION))) {
            execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @AfterEach
    void dropTheTable() throws SQLException {
        execute("drop table error_message");
    }

    /** Tablo yalnızca değişiklikleri tutar, boş başlar: değişikliği olmayan kodun mesajı dosyadan gelir. */
    @Test
    void anEmptyTableHasNoOverrides() {
        assertThat(store.findAll()).isEmpty();
        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();
    }

    @Test
    void aSavedMessageIsFoundInItsLanguageOnly() {
        Instant before = Instant.now().minusSeconds(5);

        ErrorMessageOverride saved = store.save("PLT-SEC-0001", "tr", "Önce giriş yapın.", ADA);

        assertThat(saved.code()).isEqualTo("PLT-SEC-0001");
        assertThat(saved.locale()).isEqualTo("tr");
        assertThat(saved.message()).isEqualTo("Önce giriş yapın.");
        assertThat(saved.updatedBy()).isEqualTo(ADA);
        assertThat(saved.updatedAt()).isAfter(before);
        assertThat(store.find("PLT-SEC-0001", "tr")).contains("Önce giriş yapın.");
        assertThat(store.find("PLT-SEC-0001", "en")).isEmpty();
    }

    /** Aynı kod ve dil ikinci kez yazılınca satır güncellenir (tek SQL, {@code on conflict}); kim değiştirdi de. */
    @Test
    void savingTheSameCodeAndLanguageAgainReplacesTheMessage() {
        ErrorMessageOverride first = store.save("PLT-SEC-0001", "tr", "Önce giriş yapın.", ADA);

        ErrorMessageOverride second = store.save("PLT-SEC-0001", "tr", "Lütfen giriş yapın.", LINUS);

        assertThat(store.findAll()).singleElement().isEqualTo(second);
        assertThat(second.message()).isEqualTo("Lütfen giriş yapın.");
        assertThat(second.updatedBy()).isEqualTo(LINUS);
        assertThat(second.updatedAt()).isAfterOrEqualTo(first.updatedAt());
    }

    /** Yönetici listesi koda, sonra dile göre sıralı. */
    @Test
    void theListIsOrderedByCodeAndLanguage() {
        store.save("PLT-SEC-0002", "tr", "Yetkiniz yok.", ADA);
        store.save("PLT-SEC-0001", "tr", "Önce giriş yapın.", ADA);
        store.save("PLT-SEC-0001", "en", "Sign in first.", ADA);

        assertThat(store.findAll())
                .extracting(override -> override.code() + "|" + override.locale())
                .containsExactly("PLT-SEC-0001|en", "PLT-SEC-0001|tr", "PLT-SEC-0002|tr");
    }

    /** Silinen değişikliğin yerine dosyadaki mesaj geri gelir; olmayan satırı silmek hata değildir. */
    @Test
    void aDeletedOverrideIsGoneAndDeletingTwiceIsHarmless() {
        store.save("PLT-SEC-0001", "tr", "Önce giriş yapın.", ADA);
        store.save("PLT-SEC-0001", "en", "Sign in first.", ADA);

        store.delete("PLT-SEC-0001", "tr");
        store.delete("PLT-SEC-0001", "tr");

        assertThat(store.find("PLT-SEC-0001", "tr")).isEmpty();
        assertThat(store.find("PLT-SEC-0001", "en")).contains("Sign in first.");
    }

    /** Tablonun kendi kuralları: dil bölgesiz bir dil kodu, mesaj boş değil. API'den geçmeyen elle SQL'e karşı. */
    @Test
    void theTableRejectsARegionAndABlankMessage() {
        assertThatThrownBy(() -> store.save("PLT-SEC-0001", "en-GB", "Sign in first.", ADA))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> store.save("PLT-SEC-0001", "tr", "   ", ADA))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(store.findAll()).isEmpty();
    }

    private static PGSimpleDataSource dataSource(String user, String password) {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(ReservationPostgres.jdbcUrl());
        dataSource.setUser(user);
        dataSource.setPassword(password);
        return dataSource;
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = owner.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
