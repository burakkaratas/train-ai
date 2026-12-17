package com.reservation.platform.i18n;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.IllformedLocaleException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.LocaleResolver;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

/**
 * İsteğin dili, üç adımda (ADR-0017):
 *
 * <ol>
 *   <li><b>Kullanıcının profildeki dili:</b> Keycloak'taki {@code locale} özniteliği, token'da {@value #CLAIM} claim'i.
 *       Kullanıcı bir kez seçer, her cihazda ve istek dışı mesajlarda (e-posta) aynı dil kullanılır.
 *   <li><b>{@code Accept-Language} başlığı:</b> RFC 4647 "lookup" eşleşmesi, {@code q} değerlerine göre:
 *       {@code en-GB} → {@code en}; {@code de, en;q=0.5} → {@code en}; {@code en;q=0.4, tr;q=0.9} → {@code tr}.
 *   <li><b>Varsayılan dil:</b> {@code reservation.i18n.default-locale}, yapılandırmadan.
 * </ol>
 *
 * <p>Desteklenmeyen bir dil (claim'de {@code de}) ya da bozuk bir başlık hata değildir: bir sonraki adıma geçilir.
 * Böylece yanıtın dili hep desteklenen dillerden biridir ve {@code Content-Language} başlığı doğru olur.
 *
 * <p><b>Başlık neden Spring'in {@link AcceptHeaderLocaleResolver}'ıyla okunmuyor?</b> O, servlet container'ın
 * {@code request.getLocale()} değerine dayanır. Tomcat, başlıkta kabul edilen hiçbir dil kalmadığında JVM'in diline
 * ({@code Locale.getDefault()}) döner. {@code Accept-Language: en;q=0} ("İngilizce istemiyorum") isteği İngilizce bir
 * sunucuda {@code en-US} olur ve Spring onu {@code en} ile eşler: istemci tam istemediği dilde yanıt alır. Burada başlık JDK'nın RFC 4647 uygulamasıyla ({@link Locale#lookup}) okunur; JVM'in
 * dili hiçbir adımda kullanılmaz.
 *
 * <p>Spring MVC bu sınıfı {@code localeResolver} adıyla bulur ve {@code LocaleContextHolder}'ı doldurur. Güvenlik
 * zincirinin 401/403 yanıtları MVC'den önce yazılır; onlar da bu sınıfı doğrudan çağırır, bu yüzden dil her yanıtta
 * aynı kurala uyar.
 */
public final class ReservationLocaleResolver implements LocaleResolver {

    /** Keycloak'ın {@code profile} kapsamındaki hazır {@code locale} eşleyicisinin yazdığı claim. */
    public static final String CLAIM = "locale";

    private final I18nProperties properties;

    public ReservationLocaleResolver(I18nProperties properties) {
        this.properties = properties;
    }

    @Override
    public Locale resolveLocale(HttpServletRequest request) {
        return fromProfile()
                .or(() -> fromHeader(request.getHeader(HttpHeaders.ACCEPT_LANGUAGE)))
                .orElse(properties.defaultLocale());
    }

    /**
     * Dil istekten okunur, sunucu saklamaz: değiştirmek için kullanıcı profilini ya da başlığı değiştirir. Spring'in
     * başlık çözücüsü gibi davranır ve onun hatasını verir.
     */
    @Override
    public void setLocale(HttpServletRequest request, @Nullable HttpServletResponse response, @Nullable Locale locale) {
        new AcceptHeaderLocaleResolver().setLocale(request, response, locale);
    }

    private Optional<Locale> fromProfile() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwt)) {
            return Optional.empty();
        }
        String claim = jwt.getToken().getClaimAsString(CLAIM);
        if (claim == null || claim.isBlank()) {
            return Optional.empty();
        }
        try {
            return properties.supported(
                    new Locale.Builder().setLanguageTag(claim).build());
        } catch (IllformedLocaleException e) {
            return Optional.empty();
        }
    }

    private Optional<Locale> fromHeader(@Nullable String header) {
        if (header == null || header.isBlank()) {
            return Optional.empty();
        }
        List<Locale.LanguageRange> ranges;
        try {
            ranges = Locale.LanguageRange.parse(header);
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
        // lookup: q sırasıyla dener, bulamazsa aralığı kısaltır (en-GB → en). "*" aralığı atlanır.
        return Optional.ofNullable(Locale.lookup(ranges, properties.supportedLocales()));
    }
}
