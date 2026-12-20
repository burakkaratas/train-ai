package com.reservation.platform.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.json.JsonWriter.MemberPath;
import org.springframework.boot.json.JsonWriter.Members;
import org.springframework.boot.json.JsonWriter.ValueProcessor;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/**
 * Hassas anahtarın değeri satıra girmez (ADR-0060): adı parola, token, kart, IBAN, e-posta, adres ya da telefon olan
 * her alan ({@code addKeyValue}, MDC) {@value #MASK} olarak yazılır. Savunmanın ikinci katı: birincisi kod (yasak alan
 * yazılmaz, {@code StructuredLoggingIT} anahtarı görünce kırılır), üçüncüsü Collector'ın değer kalıplarına bakan
 * maskesi (ADR-0059). Anahtar silinmez: deneme görünür kalır.
 *
 * <p>Ad, büyük-küçük harf ve ayırıcıdan bağımsız parçalarına ayrılır: {@code cardNumber}, {@code card_number} ve
 * {@code http.request.headers.authorization} aynı kurala düşer. Mesajın ({@code message}) ve exception mesajının
 * metnine bakılmaz; oradaki kart numarasını Collector maskeler, kodun oraya kişisel veri koymaması kuraldır.
 *
 * <p>Boot bu sınıfı {@code META-INF/spring.factories} üzerinden bulur ve yalnızca JSON biçiminde çalıştırır; Logback'in
 * olay tipine bağlıdır, servis kodu Logback'i görmez (ArchUnit {@code LOGGING_GOES_THROUGH_SLF4J}).
 */
public final class SensitiveKeysJsonMembersCustomizer implements StructuredLoggingJsonMembersCustomizer<ILoggingEvent> {

    static final String MASK = "****";

    private static final Set<String> SENSITIVE = Set.of(
            "password",
            "passwd",
            "pwd",
            "secret",
            "token",
            "authorization",
            "cookie",
            "apikey",
            "email",
            "mail",
            "card",
            "pan",
            "cvv",
            "cvc",
            "iban",
            "address",
            "phone");

    private static final Pattern CAMEL_CASE = Pattern.compile("([a-z0-9])([A-Z])");
    private static final Pattern SEPARATORS = Pattern.compile("[._\\-]+");

    @Override
    public void customize(Members<ILoggingEvent> members) {
        members.applyingValueProcessor((ValueProcessor<Object>) (path, value) -> isSensitive(path) ? MASK : value);
    }

    static boolean isSensitive(@Nullable MemberPath path) {
        return path != null && path.name() != null && isSensitiveName(path.name());
    }

    /** Alan adı hassas mı: parçaları ayırıcıdan ve büyük harften bölünür ({@code cardNumber}, {@code card_number}). */
    public static boolean isSensitiveName(String name) {
        String[] parts =
                SEPARATORS.split(CAMEL_CASE.matcher(name).replaceAll("$1_$2").toLowerCase(Locale.ROOT));
        return Arrays.stream(parts).anyMatch(SENSITIVE::contains) || SENSITIVE.contains(String.join("", parts));
    }
}
