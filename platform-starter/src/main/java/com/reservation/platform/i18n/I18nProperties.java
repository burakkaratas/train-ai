package com.reservation.platform.i18n;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Desteklenen diller ve varsayılan dil ({@code reservation.i18n.*}). Varsayılanlar beş projede aynı; bir servis
 * {@code application.yaml} ile değiştirebilir.
 *
 * <p>Varsayılan dil <b>yapılandırmadan</b> gelir, JVM'in {@link Locale#getDefault()} değerinden değil. Aynı imaj
 * İngilizce bir sunucuda da Türkçe bir sunucuda da aynı davranmalı.
 *
 * @param defaultLocale istek desteklenen hiçbir dili istemediğinde ve bir mesajın çevirisi bulunmadığında
 * @param supportedLocales yanıt verilebilen diller; hata kataloğunun her dil için bir dosyası vardır
 */
@ConfigurationProperties("reservation.i18n")
public record I18nProperties(
        @DefaultValue("tr") Locale defaultLocale,
        @DefaultValue({"tr", "en"}) List<Locale> supportedLocales) {

    public I18nProperties {
        supportedLocales = List.copyOf(supportedLocales);
        if (!supportedLocales.contains(defaultLocale)) {
            // Uygulama açılmaz; log satırı: "PLT-SYS-0003 [reservation.i18n.default-locale, de, [tr, en]]".
            throw new SystemException(
                    PlatformErrorCodes.CONFIGURATION_INVALID,
                    null,
                    "reservation.i18n.default-locale",
                    defaultLocale,
                    supportedLocales);
        }
    }

    /** Beş projenin varsayılanı: Türkçe ve İngilizce, varsayılan Türkçe. Testler ve yapılandırmasız kullanım için. */
    public static I18nProperties defaults() {
        return new I18nProperties(Locale.forLanguageTag("tr"), List.of(Locale.forLanguageTag("tr"), Locale.ENGLISH));
    }

    /** Desteklenen dillerden {@code candidate} ile aynı dilde olan: {@code en-GB} → {@code en}. */
    public Optional<Locale> supported(Locale candidate) {
        return supportedLocales.stream()
                .filter(locale -> locale.getLanguage().equals(candidate.getLanguage()))
                .findFirst();
    }
}
