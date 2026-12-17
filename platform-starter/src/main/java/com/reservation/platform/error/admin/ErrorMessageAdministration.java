package com.reservation.platform.error.admin;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.ValidationException;
import com.reservation.platform.error.catalog.ClasspathErrorCatalog;
import com.reservation.platform.error.catalog.ErrorMessageOverride;
import com.reservation.platform.error.catalog.ErrorMessageStore;
import com.reservation.platform.i18n.I18nProperties;
import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * Mesaj değişikliğinin kuralları (ADR-0026). Dosyadaki mesaj build sırasında denetlenir ({@code ErrorCatalogTest});
 * veritabanına yazılan mesaj o denetimden geçmez. Aynı kuralların en önemlileri burada, kaydetmeden önce:
 *
 * <ul>
 *   <li>Anahtar katalogda var: yeni bir kod uydurulamaz, kodu fırlatan kod da yoktur (404 {@code PLT-BUS-0001}).
 *   <li>Dil desteklenen dillerden biri, bölgesiz ({@code en}, {@code en-GB} değil; 400 {@code PLT-VAL-0008}).
 *   <li>Mesaj geçerli bir {@code MessageFormat} (400 {@code PLT-VAL-0009}).
 *   <li>Parametre sayısı dosyadakiyle aynı (400 {@code PLT-VAL-0010}): fazlası boş kalır, eksiği bilgiyi yutar.
 * </ul>
 */
final class ErrorMessageAdministration {

    private final ErrorMessageStore store;
    private final ClasspathErrorCatalog files;
    private final I18nProperties i18n;

    ErrorMessageAdministration(ErrorMessageStore store, ClasspathErrorCatalog files, I18nProperties i18n) {
        this.store = store;
        this.files = files;
        this.i18n = i18n;
    }

    List<ErrorMessageOverride> list() {
        return store.findAll();
    }

    ErrorMessageOverride put(String code, String languageTag, String message, UUID admin) {
        Locale locale = supported(languageTag);
        int expected = argumentCount(code, locale);
        int actual = argumentCountOf(message, locale);
        if (actual != expected) {
            throw new ValidationException(PlatformErrorCodes.MESSAGE_ARGUMENTS_MISMATCH, expected, actual);
        }
        return store.save(code, locale.getLanguage(), message, admin);
    }

    void delete(String code, String languageTag) {
        store.delete(code, supported(languageTag).getLanguage());
    }

    private Locale supported(String languageTag) {
        Locale requested = Locale.forLanguageTag(languageTag);
        return i18n.supported(requested)
                .filter(locale -> locale.getLanguage().equals(languageTag))
                .orElseThrow(() -> new ValidationException(
                        PlatformErrorCodes.LANGUAGE_UNSUPPORTED, languageTag, languagesOf(i18n.supportedLocales())));
    }

    /** Dosyadaki mesajın parametre sayısı; bu dilde yoksa varsayılan dildeki. İkisinde de yoksa anahtar yok. */
    private int argumentCount(String code, Locale locale) {
        OptionalInt count = files.argumentCount(code, locale);
        if (count.isEmpty()) {
            count = files.argumentCount(code, i18n.defaultLocale());
        }
        return count.orElseThrow(
                () -> new BusinessException(Reason.NOT_FOUND, PlatformErrorCodes.CATALOG_KEY_UNKNOWN, code));
    }

    private static int argumentCountOf(String message, Locale locale) {
        try {
            return new MessageFormat(message, locale).getFormatsByArgumentIndex().length;
        } catch (IllegalArgumentException exception) {
            throw new ValidationException(PlatformErrorCodes.MESSAGE_FORMAT_INVALID, exception.getMessage());
        }
    }

    private static String languagesOf(List<Locale> locales) {
        return String.join(", ", locales.stream().map(Locale::getLanguage).toList());
    }
}
