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
 * Classpath'teki iki dosyadan okuyan katalog:
 *
 * <ul>
 *   <li>{@value #PLATFORM_BASENAME}.properties: platform-starter'ın ortak kodları ({@code PLT-...}) ve yanıt
 *       başlıkları, bu jar'ın içinde.
 *   <li>{@value #SERVICE_BASENAME}.properties: servisin kendi kodları ({@code EVT-...}), servisin
 *       {@code src/main/resources} klasöründe.
 * </ul>
 *
 * <p>Mesajlar Java {@code MessageFormat} biçimindedir: {@code {0}}, {@code {1}}. <b>Kesme işareti iki kez yazılır</b>
 * ({@code token''ı}). Tek kesme işareti MessageFormat'ta alıntı başlatır, mesajın geri kalanı bozulur. Kural her mesaj
 * için aynı olsun diye {@code alwaysUseMessageFormat} açık: parametresiz mesaj da aynı kurala uyar.
 * {@code ErrorCatalogTest} tek kesme işaretini yakalar.
 *
 * <p>Dil şimdilik sabit: Türkçe. Kullanıcının diline göre seçim step-01.18'de gelecek.
 */
public final class ClasspathErrorCatalog implements ErrorCatalog {

    public static final String PLATFORM_BASENAME = "errors/platform-messages";
    public static final String SERVICE_BASENAME = "errors/messages";

    private static final Logger LOG = LoggerFactory.getLogger(ClasspathErrorCatalog.class);
    private static final Locale TURKISH = Locale.forLanguageTag("tr");

    private final ResourceBundleMessageSource messages = new ResourceBundleMessageSource();

    public ClasspathErrorCatalog() {
        messages.setBasenames(SERVICE_BASENAME, PLATFORM_BASENAME);
        // .properties dosyaları UTF-8. Varsayılan ISO-8859-1 olurdu ve "ğ", "ş" bozulurdu.
        messages.setDefaultEncoding(StandardCharsets.UTF_8.name());
        // JVM'in diline düşmesin: makinenin dili ne olursa olsun aynı dosya seçilir.
        messages.setFallbackToSystemLocale(false);
        messages.setAlwaysUseMessageFormat(true);
    }

    @Override
    public Optional<String> find(String key, List<@Nullable Object> args) {
        try {
            return Optional.of(messages.getMessage(key, args.toArray(), TURKISH));
        } catch (NoSuchMessageException e) {
            return Optional.empty();
        }
    }

    @Override
    public String message(String code, List<@Nullable Object> args) {
        return find(code, args).orElseGet(() -> {
            LOG.warn("Error code {} is missing from the error catalog", code);
            return code;
        });
    }
}
