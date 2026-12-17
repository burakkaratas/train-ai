package com.reservation.platform.error.catalog;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Güvenli düşüş, her katalog için aynı (ADR-0017): istenen dil → varsayılan dil → kodun kendisi. Katalog yalnızca bir
 * dildeki mesajı bulmayı ({@link #exact}) yazar; dil düşüşü ve uyarı logları burada.
 */
public abstract class AbstractErrorCatalog implements ErrorCatalog {

    private final Logger log = LoggerFactory.getLogger(getClass());
    private final Locale defaultLocale;

    /** @param defaultLocale istenen dilde mesaj yoksa kullanılan dil ({@code reservation.i18n.default-locale}) */
    protected AbstractErrorCatalog(Locale defaultLocale) {
        this.defaultLocale = defaultLocale;
    }

    /** Anahtarın tam olarak bu dildeki mesajı; başka dile düşmez. */
    protected abstract Optional<String> exact(String key, List<@Nullable Object> args, Locale locale);

    @Override
    public final Optional<String> find(String key, List<@Nullable Object> args, Locale locale) {
        Optional<String> requested = exact(key, args, locale);
        if (requested.isPresent() || locale.getLanguage().equals(defaultLocale.getLanguage())) {
            return requested;
        }
        Optional<String> fallback = exact(key, args, defaultLocale);
        if (fallback.isPresent()) {
            log.warn("Error catalog has no {} message for {}, using {}", locale, key, defaultLocale);
        }
        return fallback;
    }

    @Override
    public final String message(String code, List<@Nullable Object> args, Locale locale) {
        return find(code, args, locale).orElseGet(() -> {
            log.warn("Error code {} is missing from the error catalog", code);
            return code;
        });
    }
}
