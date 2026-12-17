package com.reservation.platform.error.catalog;

import java.nio.charset.StandardCharsets;
import java.text.MessageFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;
import org.springframework.context.NoSuchMessageException;
import org.springframework.context.support.ResourceBundleMessageSource;

/**
 * Classpath'teki dosyalardan okuyan katalog. Her dil ayrı bir dosyadır ({@code _tr}, {@code _en}):
 *
 * <ul>
 *   <li>{@value #PLATFORM_BASENAME}_*.properties: platform-starter'ın ortak kodları ({@code PLT-...}), yanıt
 *       başlıkları ve Bean Validation kısıtlarının mesajları, bu jar'ın içinde.
 *   <li>{@value #SERVICE_BASENAME}_*.properties: servisin kendi kodları ({@code INV-...}), servisin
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
public final class ClasspathErrorCatalog extends AbstractErrorCatalog {

    public static final String PLATFORM_BASENAME = "errors/platform-messages";
    public static final String SERVICE_BASENAME = "errors/messages";

    private final Messages messages = new Messages();

    /** @param defaultLocale istenen dilde mesaj yoksa kullanılan dil ({@code reservation.i18n.default-locale}) */
    public ClasspathErrorCatalog(Locale defaultLocale) {
        super(defaultLocale);
        messages.setBasenames(SERVICE_BASENAME, PLATFORM_BASENAME);
        // .properties dosyaları UTF-8. Varsayılan ISO-8859-1 olurdu ve "ğ", "ş" bozulurdu.
        messages.setDefaultEncoding(StandardCharsets.UTF_8.name());
        // JVM'in diline düşmesin: makinenin dili ne olursa olsun yalnızca istenen dilin dosyası aranır.
        messages.setFallbackToSystemLocale(false);
        messages.setAlwaysUseMessageFormat(true);
    }

    @Override
    protected Optional<String> exact(String key, List<@Nullable Object> args, Locale locale) {
        try {
            return Optional.of(messages.getMessage(key, args.toArray(), locale));
        } catch (NoSuchMessageException e) {
            return Optional.empty();
        }
    }

    /**
     * Dosyadaki mesajın kaç parametre aldığı: en büyük {@code {n}} + 1. Anahtar bu dilin dosyasında yoksa boş.
     * Yönetici bir mesajı veritabanında değiştirirken parametre sayısı aynı kalmalı (ADR-0026): {@code {1}} kullanan
     * bir çeviri, tek parametreli bir kodda boş kalır.
     */
    public OptionalInt argumentCount(String key, Locale locale) {
        MessageFormat format = messages.format(key, locale);
        return format == null ? OptionalInt.empty() : OptionalInt.of(format.getFormatsByArgumentIndex().length);
    }

    /** Spring'in dosya okuyucusu; ayrıştırılmış mesaja ({@link MessageFormat}) erişmek için açılmış hâli. */
    private static final class Messages extends ResourceBundleMessageSource {

        @Nullable
        MessageFormat format(String key, Locale locale) {
            return resolveCode(key, locale);
        }
    }
}
