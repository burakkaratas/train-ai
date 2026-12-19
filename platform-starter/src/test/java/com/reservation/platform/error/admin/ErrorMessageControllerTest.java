package com.reservation.platform.error.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.reservation.platform.error.ValidationException;
import com.reservation.platform.error.catalog.ClasspathErrorCatalog;
import com.reservation.platform.error.catalog.ErrorMessageOverride;
import com.reservation.platform.error.catalog.ErrorMessageStore;
import com.reservation.platform.i18n.I18nProperties;
import com.reservation.platform.security.AuthenticatedUser;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Yönetici API'sinin metotları (ADR-0026), HTTP olmadan: değiştiren yönetici token'dan gelir, yanıt kaydedilen satırdır,
 * silinen değişiklik listeden çıkar. Yetki ({@code ADMIN}) ve HTTP ayrıntıları servislerin
 * {@code ErrorMessageOverrideIT}'sinde.
 */
class ErrorMessageControllerTest {

    private static final AuthenticatedUser ADA =
            new AuthenticatedUser(UUID.fromString("55555555-5555-4555-8555-555555555555"), "ada", Set.of("ADMIN"));

    private static final Instant SAVED_AT = Instant.parse("2026-12-19T10:15:30Z");

    private final InMemoryStore store = new InMemoryStore();
    private final ErrorMessageController controller = new ErrorMessageController(new ErrorMessageAdministration(
            store, new ClasspathErrorCatalog(I18nProperties.defaults().defaultLocale()), I18nProperties.defaults()));

    @Test
    void aPutIsSavedInTheNameOfTheAdministrator() {
        ErrorMessageResponse saved =
                controller.put("PLT-SEC-0002", "en", new ErrorMessageRequest("Not allowed for you."), ADA);

        assertThat(saved)
                .isEqualTo(new ErrorMessageResponse("PLT-SEC-0002", "en", "Not allowed for you.", SAVED_AT, ADA.id()));
        assertThat(store.find("PLT-SEC-0002", "en")).contains("Not allowed for you.");
    }

    @Test
    void theListShowsEveryOverride() {
        controller.put("PLT-SEC-0002", "tr", new ErrorMessageRequest("Yetkiniz yok."), ADA);
        controller.put("PLT-SEC-0002", "en", new ErrorMessageRequest("Not allowed."), ADA);

        assertThat(controller.list())
                .extracting(ErrorMessageResponse::locale, ErrorMessageResponse::message)
                .containsExactly(tuple("en", "Not allowed."), tuple("tr", "Yetkiniz yok."));
    }

    @Test
    void aDeletedOverrideLeavesTheList() {
        controller.put("PLT-SEC-0002", "tr", new ErrorMessageRequest("Yetkiniz yok."), ADA);

        controller.delete("PLT-SEC-0002", "tr");

        assertThat(controller.list()).isEmpty();
    }

    /** Silmek de desteklenen bir dil ister: başka dildeki "değişiklik" hiç var olamaz. */
    @Test
    void deletingInAnUnsupportedLanguageIsRejected() {
        assertThatThrownBy(() -> controller.delete("PLT-SEC-0002", "de"))
                .isInstanceOfSatisfying(
                        ValidationException.class,
                        rejected -> assertThat(rejected.code()).isEqualTo("PLT-VAL-0008"));
    }

    /** Tablonun yerine: kod ve dile göre sıralı, kayıt anı sabit. */
    private static final class InMemoryStore implements ErrorMessageStore {

        private final Map<String, ErrorMessageOverride> rows = new TreeMap<>();

        @Override
        public Optional<String> find(String code, String locale) {
            return Optional.ofNullable(rows.get(code + "|" + locale)).map(ErrorMessageOverride::message);
        }

        @Override
        public List<ErrorMessageOverride> findAll() {
            return List.copyOf(rows.values());
        }

        @Override
        public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
            var override = new ErrorMessageOverride(code, locale, message, SAVED_AT, updatedBy);
            rows.put(code + "|" + locale, override);
            return override;
        }

        @Override
        public void delete(String code, String locale) {
            rows.remove(code + "|" + locale);
        }
    }
}
