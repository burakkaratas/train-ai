package com.reservation.platform.i18n;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.SystemException;
import java.util.List;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Dil seçiminin üç adımı (ADR-0017): profil, {@code Accept-Language}, varsayılan. */
class ReservationLocaleResolverTest {

    private final ReservationLocaleResolver resolver = new ReservationLocaleResolver(I18nProperties.defaults());

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest(name = "Accept-Language \"{0}\" -> {1}")
    @CsvSource(
            nullValues = "YOK",
            value = {
                "YOK,                     tr", // başlık yok: varsayılan
                "en,                      en",
                "en-GB,                   en", // aynı dil, bölge desteklenmiyor
                "tr-TR,                   tr",
                "de,                      tr", // desteklenmeyen dil: varsayılan
                "'de, en;q=0.5',          en", // q sırası: ilk desteklenen
                "'en;q=0.4, tr;q=0.9',    tr", // sıra değil q belirler
                "'tr-TR, en;q=0.8',       tr",
                "*,                       tr",
                "'en;q=0',                tr", // q=0: "istemiyorum"; JVM'in diline düşmez
            })
    void acceptLanguageIsMatchedAgainstSupportedLanguages(@Nullable String header, String expected) {
        assertThat(resolver.resolveLocale(request(header))).isEqualTo(Locale.forLanguageTag(expected));
    }

    @ParameterizedTest(name = "claim {0} + Accept-Language {1} -> {2}")
    @CsvSource({
        "en,     tr, en", // profil başlıktan önce gelir
        "tr,     en, tr",
        "en-US,  tr, en",
        "de,     en, en", // desteklenmeyen profil dili: başlığa geçilir
        "'',     en, en", // boş claim
        "'@@@',  en, en", // bozuk claim hata değildir
    })
    void profileLanguageWinsOverTheHeader(String claim, String header, String expected) {
        Jwt jwt = Jwt.withTokenValue("t")
                .header("alg", "none")
                .subject("user")
                .claim(ReservationLocaleResolver.CLAIM, claim)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        assertThat(resolver.resolveLocale(request(header))).isEqualTo(Locale.forLanguageTag(expected));
    }

    /** Varsayılan dil desteklenenler arasında değilse uygulama açılmaz. */
    @Test
    void defaultLanguageMustBeSupported() {
        assertThatThrownBy(() -> new I18nProperties(Locale.GERMAN, List.of(Locale.ENGLISH)))
                .isInstanceOf(SystemException.class)
                .hasMessageContaining("PLT-SYS-0003");
    }

    private static MockHttpServletRequest request(@Nullable String acceptLanguage) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (acceptLanguage != null) {
            request.addHeader("Accept-Language", acceptLanguage);
        }
        return request;
    }
}
