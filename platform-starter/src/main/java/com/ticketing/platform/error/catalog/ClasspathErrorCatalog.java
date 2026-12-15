package com.ticketing.platform.error.catalog;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.NoSuchMessageException;
import org.springframework.context.support.ResourceBundleMessageSource;

/**
 * Classpath'teki dosyalardan okuyan katalog. Her dil ayrı bir dosyadır ({@code _tr}, {@code _en}):
 *
 * <ul>
 *   <li>{@value #PLATFORM_BASENAME}_*.properties: platform-starter'ın ortak kodları ({@code PLT-...}), yanıt
 *       başlıkları ve Bean Validation kısıtlarının mesajları, bu jar'ın içinde.
 *   <li>{@value #SERVICE_BASENAME}_*.properties: servisin kendi kodları ({@code EVT-...}), servisin
 *       {@code src/main/resources} klasöründe.
 * </ul>
 *
 * <p><b>Dilsiz dosya yoktur</b> ({@code messages.properties}). Java'nın {@code ResourceBundle}'ı onu her dilin
 * gizli yedeği yapar: İngilizce dosyada eksik bir mesaj sessizce dilsiz dosyadan gelir ve eksik çeviri fark edilmez.
 * Burada yedek açıktır ve loglanır: istenen dil → varsayılan dil → kod. {@code ErrorCatalogTest} dilsiz dosyayı reddeder.
 *
 * <p>Mesajlar Java {@code MessageFormat} biçimindedir: {@code {0}}, {@code {1}}. Sayı ve tarih parametreleri dile
 * göre biçimlenir: {@code 1500} Türkçede "1.500", İngilizcede "1,500". <b>Kesme işareti iki kez yazılır</b>
 * ({@code token''ı}). Tek kesme işareti MessageFormat'ta alıntı başlatır, mesajın geri kalanı bozulur. Kural her mesaj
 * için aynı olsun diye {@code alwaysUseMessageFormat} açık: parametresiz mesaj da aynı kurala uyar.
 */
public final class ClasspathErrorCatalog implements ErrorCatalog {

    public static final String PLATFORM_BASENAME = "errors/platform-messages";
    public static final String SERVICE_BASENAME = "errors/messages";

    private static final Logger LOG = LoggerFactory.getLogger(ClasspathErrorCatalog.class);

    private final ResourceBundleMessageSource messages = new ResourceBundleMessageSource();
    private final Locale defaultLocale;

    /** @param defaultLocale istenen dilde mesaj yoksa kullanılan dil ({@code ticketing.i18n.default-locale}) */
    public ClasspathErrorCatalog(Locale defaultLocale) {
        this.defaultLocale = defaultLocale;
        messages.setBasenames(SERVICE_BASENAME, PLATFORM_BASENAME);
        // .properties dosyaları UTF-8. Varsayılan ISO-8859-1 olurdu ve "ğ", "ş" bozulurdu.
        messages.setDefaultEncoding(StandardCharsets.UTF_8.name());
        // JVM'in diline düşmesin: makinenin dili ne olursa olsun yalnızca istenen dilin dosyası aranır.
        messages.setFallbackToSystemLocale(false);
        messages.setAlwaysUseMessageFormat(true);
    }

    @Override
    public Optional<String> find(String key, List<@Nullable Object> args, Locale locale) {
        Optional<String> requested = lookup(key, args, locale);
        if (requested.isPresent() || locale.getLanguage().equals(defaultLocale.getLanguage())) {
            return requested;
        }
        Optional<String> fallback = lookup(key, args, defaultLocale);
        if (fallback.isPresent()) {
            LOG.warn("Error catalog has no {} message for {}, using {}", locale, key, defaultLocale);
        }
        return fallback;
    }

    @Override
    public String message(String code, List<@Nullable Object> args, Locale locale) {
        return find(code, args, locale).orElseGet(() -> {
            LOG.warn("Error code {} is missing from the error catalog", code);
            return code;
        });
    }

    private Optional<String> lookup(String key, List<@Nullable Object> args, Locale locale) {
        try {
            return Optional.of(messages.getMessage(key, args.toArray(), locale));
        } catch (NoSuchMessageException e) {
            return Optional.empty();
        }
    }
}
