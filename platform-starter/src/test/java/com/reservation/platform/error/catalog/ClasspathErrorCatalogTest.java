package com.reservation.platform.error.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Katalogun dil seçimi ve güvenli düşüşü (ADR-0017). Test kataloğu {@code src/test/resources/errors}: bir servisin
 * dosyaları gibi, ama bilerek yalnızca Türkçe bir mesaj içerir.
 */
class ClasspathErrorCatalogTest {

    private static final Locale TURKISH = Locale.forLanguageTag("tr");
    private static final Locale GERMAN = Locale.GERMAN;

    private final ClasspathErrorCatalog catalog = new ClasspathErrorCatalog(TURKISH);

    @Test
    void messageIsInTheRequestedLanguage() {
        assertThat(catalog.message("PLT-SEC-0002", List.of(), TURKISH)).isEqualTo("Bu işlem için yetkiniz yok.");
        assertThat(catalog.message("PLT-SEC-0002", List.of(), Locale.ENGLISH))
                .isEqualTo("You are not allowed to perform this operation.");
    }

    /**
     * Parametresiz mesaj da MessageFormat'tan geçer: dosyadaki "token''ı" kullanıcıya "token'ı" olarak gider. Spring
     * varsayılanında parametresiz mesaj olduğu gibi döner ve kesme işareti iki kez görünürdü.
     */
    @Test
    void apostropheIsUnescapedEvenWithoutArguments() {
        assertThat(catalog.message("PLT-SEC-0001", List.of(), TURKISH))
                .isEqualTo("Bu istek geçerli bir erişim token'ı gerektirir.");
    }

    @Test
    void regionalVariantUsesTheLanguageFile() {
        assertThat(catalog.message("PLT-SEC-0002", List.of(), Locale.UK))
                .isEqualTo("You are not allowed to perform this operation.");
    }

    /** Sayılar dile göre biçimlenir: Türkçede binlik ayracı nokta, İngilizcede virgül. */
    @Test
    void numbersAreFormattedForTheLanguage() {
        assertThat(catalog.message("PLT-VAL-0106", List.of(1500L), TURKISH))
                .isEqualTo("1.500 ya da daha büyük olmalı.");
        assertThat(catalog.message("PLT-VAL-0106", List.of(1500L), Locale.ENGLISH))
                .isEqualTo("Must be greater than or equal to 1,500.");
    }

    /** Desteklenmeyen dil ya da eksik çeviri: varsayılan dil. JVM'in dili hiç kullanılmaz. */
    @Test
    void missingLanguageFallsBackToTheDefaultLanguage() {
        assertThat(catalog.message("PLT-SEC-0002", List.of(), GERMAN)).isEqualTo("Bu işlem için yetkiniz yok.");
        assertThat(catalog.message("TST-BUS-0001", List.of("x"), Locale.ENGLISH))
                .isEqualTo("Yalnızca Türkçe yazılmış: x");
    }

    @Test
    void unknownCodeFallsBackToTheCodeItself() {
        assertThat(catalog.message("TST-BUS-9999", List.of(), Locale.ENGLISH)).isEqualTo("TST-BUS-9999");
        assertThat(catalog.find("TST-BUS-9999", List.of(), Locale.ENGLISH)).isEmpty();
    }

    @Test
    void titleOfTheStatusIsTranslatedToo() {
        assertThat(catalog.find("problem.title.409", List.of(), Locale.ENGLISH)).contains("Conflict");
        assertThat(catalog.find("problem.title.409", List.of(), TURKISH)).contains("Çakışma");
    }
}
