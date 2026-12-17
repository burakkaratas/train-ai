package com.reservation.platform.error.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ReservationException;
import com.reservation.platform.error.ValidationException;
import com.reservation.platform.error.catalog.ClasspathErrorCatalog;
import com.reservation.platform.error.catalog.ErrorMessageOverride;
import com.reservation.platform.error.catalog.ErrorMessageStore;
import com.reservation.platform.i18n.I18nProperties;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Veritabanına yazılan mesaj, dosyadakinin build sırasında geçtiği denetimlerin en önemlilerinden geçer (ADR-0026). */
class ErrorMessageAdministrationTest {

    private static final UUID ADA = UUID.fromString("55555555-5555-4555-8555-555555555555");

    private final List<ErrorMessageOverride> saved = new ArrayList<>();
    private final ErrorMessageAdministration administration = new ErrorMessageAdministration(
            new RecordingStore(), new ClasspathErrorCatalog(Locale.forLanguageTag("tr")), I18nProperties.defaults());

    @Test
    void savesAValidMessageInTheLanguage() {
        administration.put("PLT-VAL-0106", "en", "Must be at least {0}.", ADA);

        assertThat(saved).singleElement().satisfies(override -> {
            assertThat(override.code()).isEqualTo("PLT-VAL-0106");
            assertThat(override.locale()).isEqualTo("en");
            assertThat(override.updatedBy()).isEqualTo(ADA);
        });
    }

    @Test
    void unknownKeyIsNotFound() {
        assertThatThrownBy(() -> administration.put("INV-BUS-9999", "tr", "Uydurma", ADA))
                .isInstanceOfSatisfying(BusinessException.class, exception -> {
                    assertThat(exception.reason()).isEqualTo(Reason.NOT_FOUND);
                    assertThat(exception.code()).isEqualTo("PLT-BUS-0001");
                });
        assertThat(saved).isEmpty();
    }

    @Test
    void languageMustBeSupportedAndWithoutRegion() {
        assertRejected(() -> administration.put("PLT-SEC-0002", "de", "Verboten.", ADA), "PLT-VAL-0008");
        assertRejected(() -> administration.put("PLT-SEC-0002", "en-GB", "Forbidden.", ADA), "PLT-VAL-0008");
    }

    @Test
    void messageMustBeAValidMessageFormat() {
        assertRejected(() -> administration.put("PLT-VAL-0106", "tr", "En az {0 olmalı.", ADA), "PLT-VAL-0009");
    }

    /** Dosyadaki mesaj tek parametreli: {1} boş kalırdı, parametresiz mesaj da sınırı yutardı. */
    @Test
    void messageMustTakeTheSameArguments() {
        assertRejected(() -> administration.put("PLT-VAL-0106", "tr", "{0} ile {1} arasında.", ADA), "PLT-VAL-0010");
        assertRejected(() -> administration.put("PLT-VAL-0106", "tr", "Çok küçük.", ADA), "PLT-VAL-0010");
    }

    private void assertRejected(Runnable put, String code) {
        assertThatThrownBy(put::run)
                .isInstanceOf(ValidationException.class)
                .extracting(exception -> ((ReservationException) exception).code())
                .isEqualTo(code);
        assertThat(saved).isEmpty();
    }

    private final class RecordingStore implements ErrorMessageStore {

        @Override
        public Optional<String> find(String code, String locale) {
            return Optional.empty();
        }

        @Override
        public List<ErrorMessageOverride> findAll() {
            return List.copyOf(saved);
        }

        @Override
        public ErrorMessageOverride save(String code, String locale, String message, UUID updatedBy) {
            var override = new ErrorMessageOverride(code, locale, message, Instant.EPOCH, updatedBy);
            saved.add(override);
            return override;
        }

        @Override
        public void delete(String code, String locale) {}
    }
}
