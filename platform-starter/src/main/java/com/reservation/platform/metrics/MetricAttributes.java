package com.reservation.platform.metrics;

import com.reservation.platform.logging.SensitiveKeysJsonMembersCustomizer;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Metrik özniteliklerinin anahtar disiplini (ADR-0062): bir öznitelik değeri başına Prometheus'ta bir seri açılır; kimlik
 * ya da kişisel veri öznitelik olursa seri sayısı istek sayısıyla büyür ve kişisel veri metrik deposuna sızar. Yasak
 * anahtar: kimlik gibi görünen ({@code booking.id}, {@code userId}, {@code uuid}) ya da ADR-0060'ın yasak alan adlarından
 * biri ({@code email}, {@code card}, {@code token}...) olan. Yalın {@code id} serbesttir; {@code server.address} serbesttir
 * (OpenTelemetry'nin veritabanı ve HTTP istemci metrikleri bağlanılan ana makineyi böyle yazar; değer kümesi bir iki ana
 * makinedir, posta adresi değildir). {@code client.address} listede yok: istemci IP'si kullanıcı başına bir değerdir.
 *
 * <p>Kimlik olmasa da değer kümesi sınırsız anahtarlar da yasak: {@code db.query.text}
 * (sorgu metni; JDBC ve Lettuce enstrümantasyonu noktaya yazıyor; {@code db.query.summary} kalır), istek başına değişen
 * HTTP anahtarları ({@code url.path}, {@code url.full}, {@code url.query}: yoldaki kimlik; {@code user_agent.original})
 * ve karşı ucun adresi ile geçici portu ({@code network.peer.address}, {@code network.peer.port}, {@code client.port}).
 * HTTP anahtarlarını normalde enstrümantasyonun öznitelik önerisi (advice) eler; ama SDK bir enstrümana herhangi bir
 * {@code View} eşleşince öneriyi hiç uygulamıyor ({@code ViewRegistry}, SDK 1.68), bu yüzden süzgeç onları kendisi düşürür
 * (#64). Yönlendirme kalıbı {@code http.route} ve hedefin adı {@code server.address} kalır.
 *
 * <p>Uygulandığı yer: {@link ReservationMetricsAutoConfiguration}'daki her enstrümana uygulanan {@code View}
 * ({@code setAttributeFilter}); yasak anahtar noktadan düşer, metrik kalır. Aynı sözlük her servisin
 * {@code MetricsIT}'inde toplanan noktalara karşı da denetlenir.
 */
public final class MetricAttributes {

    /** {@code booking.id}, {@code booking_id}, {@code bookingId}, {@code uuid}, {@code holderUuid}; yalın {@code id} değil. */
    private static final Pattern IDENTIFIER_KEY =
            Pattern.compile("^(?:uuid|.*(?:[._-]|[a-z0-9](?=[IU]))(?:id|Id|uuid|Uuid))$");

    /** İlk parçadan sonrası ve son parçadan öncesi (ayırıcılar nokta, alt çizgi, tire). */
    private static final Pattern AFTER_FIRST_SEGMENT = Pattern.compile("[._-].*$");

    private static final Pattern BEFORE_LAST_SEGMENT = Pattern.compile("^.*[._-]");

    private static final Set<String> ALLOWED_ADDRESS_KEYS = Set.of("server.address");

    /**
     * Kimlik değil ama değer kümesi sınırsız: sorgu metni, istek başına değişen HTTP anahtarları, karşı ucun adresi ve geçici
     * portu.
     */
    private static final Set<String> HIGH_CARDINALITY_KEYS = Set.of(
            "db.query.text",
            "url.path",
            "url.full",
            "url.query",
            "user_agent.original",
            "network.peer.address",
            "network.peer.port",
            "client.port");

    private MetricAttributes() {}

    /** Anahtar metrikte kalabilir mi ({@code View} süzgeci bu imzayı ister). */
    public static boolean isAllowedKey(String key) {
        return !isForbiddenKey(key);
    }

    /**
     * Anahtar kimlik ya da yasak alan adı mı. Yasak sözcük anahtarın ilk ya da son parçasında aranır ({@code card.number},
     * {@code user.email}, {@code customerEmail}); ortadaki parça sayılmaz ({@code http.response.status_code} gibi
     * anahtarlarda ortadaki sözcük anlam taşımaz).
     */
    public static boolean isForbiddenKey(String key) {
        if (ALLOWED_ADDRESS_KEYS.contains(key)) {
            return false;
        }
        if (HIGH_CARDINALITY_KEYS.contains(key)) {
            return true;
        }
        if (IDENTIFIER_KEY.matcher(key).find()) {
            return true;
        }
        return SensitiveKeysJsonMembersCustomizer.isSensitiveName(
                        AFTER_FIRST_SEGMENT.matcher(key).replaceFirst(""))
                || SensitiveKeysJsonMembersCustomizer.isSensitiveName(
                        BEFORE_LAST_SEGMENT.matcher(key).replaceFirst(""));
    }
}
