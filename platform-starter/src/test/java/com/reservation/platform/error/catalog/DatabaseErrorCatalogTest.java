package com.reservation.platform.error.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * Katalog zincirinin veritabanı katmanı (ADR-0026): değişiklik, aynı dildeki dosya mesajının önüne geçer; bozuk ya da
 * ulaşılamayan veritabanı hata yanıtını bozmaz. Veritabanı yerine bellekte bir sahte depo; gerçek tablo
 * servislerin {@code ErrorMessageOverrideIT} testinde.
 */
class DatabaseErrorCatalogTest {

    private static final Locale TURKISH = Locale.forLanguageTag("tr");
    private static final String ACCESS_DENIED = "PLT-SEC-0002";

    private final FakeStore store = new FakeStore();
    private final DatabaseErrorCatalog catalog =
            new DatabaseErrorCatalog(new ClasspathErrorCatalog(TURKISH), store, TURKISH);

    @Test
    void overrideReplacesTheFileMessageInItsLanguage() {
        store.put(ACCESS_DENIED, "tr", "Bu işlem yalnızca yöneticilere açık.");

        assertThat(catalog.message(ACCESS_DENIED, List.of(), TURKISH))
                .isEqualTo("Bu işlem yalnızca yöneticilere açık.");
        assertThat(catalog.message(ACCESS_DENIED, List.of(), Locale.ENGLISH))
                .isEqualTo("You are not allowed to perform this operation.");
    }

    @Test
    void withoutAnOverrideTheFileMessageIsUsed() {
        assertThat(catalog.message(ACCESS_DENIED, List.of(), TURKISH)).isEqualTo("Bu işlem için yetkiniz yok.");
    }

    /** İngilizce ne değişiklik ne dosya: varsayılan dilin değişikliği, dosyasından önce. */
    @Test
    void fallbackLanguageAlsoPrefersItsOverride() {
        store.put("TST-BUS-0001", "tr", "Değiştirildi: {0}");

        assertThat(catalog.message("TST-BUS-0001", List.of("x"), Locale.ENGLISH))
                .isEqualTo("Değiştirildi: x");
    }

    @Test
    void overrideIsFormattedForTheLanguage() {
        store.put("PLT-VAL-0106", "en", "At least {0}.");

        assertThat(catalog.message("PLT-VAL-0106", List.of(1500L), Locale.ENGLISH))
                .isEqualTo("At least 1,500.");
    }

    /** Tabloya elle yazılmış bozuk bir mesaj: kullanıcı dosyadaki mesajı görür, uyarı loglanır. */
    @Test
    void invalidOverrideFallsBackToTheFile() {
        store.put(ACCESS_DENIED, "tr", "Kapanmayan parametre {0");

        assertThat(catalog.message(ACCESS_DENIED, List.of(), TURKISH)).isEqualTo("Bu işlem için yetkiniz yok.");
    }

    @Test
    void unreachableDatabaseFallsBackToTheFile() {
        store.down = true;

        assertThat(catalog.message(ACCESS_DENIED, List.of(), TURKISH)).isEqualTo("Bu işlem için yetkiniz yok.");
    }

    private static final class FakeStore implements ErrorMessageStore {

        private final Map<String, String> messages = new HashMap<>();
        private boolean down;

        void put(String code, String locale, String message) {
            messages.put(code + "/" + locale, message);
        }

        @Override
        public Optional<String> find(String code, String locale) {
            if (down) {
                throw new DataAccessResourceFailureException("veritabanı kapalı");
            }
            return Optional.ofNullable(messages.get(code + "/" + locale));
        }

        @Override
        public List<ErrorMessageOverride> findAll() {
            return List.of();
        }

        @Override
        public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
            put(code, locale, message);
            return new ErrorMessageOverride(code, locale, message, Instant.EPOCH, updatedBy);
        }

        @Override
        public void delete(String code, String locale) {
            messages.remove(code + "/" + locale);
        }
    }
}
