package com.ticketing.platform.redis;

import com.ticketing.platform.error.PlatformErrorCodes;
import com.ticketing.platform.error.SystemException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Redis bağlantısının varsayılanları (ADR-0029): tek Redis, servis başına bir ACL kullanıcısı ve anahtar öneki. Servis
 * yalnızca önekini verir:
 *
 * <pre>{@code
 * ticketing:
 *   redis:
 *     namespace: event
 * }</pre>
 *
 * <p>Gerisi buradan gelir:
 *
 * <ul>
 *   <li>Uygulama {@code event} kullanıcısıyla bağlanır; yalnızca {@code event:} ile başlayan anahtarlara ve kanallara
 *       erişir. Adları {@link RedisNamespace} kurar.
 *   <li>Adres {@code localhost:6379} (docker compose).
 *   <li>Bağlantının adı da {@code event}: Redis'te {@code CLIENT LIST} ve yavaş komut kaydında görünür.
 *   <li>Bağlantı 2 saniyede açılmazsa, komut 1 saniyede yanıt vermezse hata. Lettuce'un varsayılanı 60 saniyedir;
 *       Redis takılınca istekler bir dakika beklerdi.
 * </ul>
 *
 * <p>Kullanıcıları ve yetkileri {@code redis/start.sh} açar.
 *
 * <p><b>Parola yalnızca {@code local} profilinde</b> varsayılanlı (kullanıcının adı, compose'daki gibi). Üretimde
 * {@code SPRING_DATA_REDIS_PASSWORD} verilmezse bağlantı açılmaz.
 *
 * <p>Önek yoksa (gateway) hiçbir şey eklenmez. Kaynak <b>en düşük önceliğe</b> eklenir: servisin
 * {@code application.yaml}'ı ve ortam değişkenleri her zaman üstün gelir.
 */
public final class RedisDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "ticketingRedisDefaults";
    static final String NAMESPACE = "ticketing.redis.namespace";
    static final String LOCAL_PROFILE = "local";

    /**
     * Önek aynı zamanda ACL kullanıcısının adı: küçük harf, rakam, alt çizgi. {@code :} anahtarın parçalarını ayırır,
     * {@code *} ve {@code ?} ACL'in anahtar kalıbında joker olurdu.
     */
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String namespace = environment.getProperty(NAMESPACE);
        if (namespace == null) {
            return;
        }
        if (!NAME.matcher(namespace).matches()) {
            // Uygulama açılmaz; log satırı: "PLT-SYS-0003 [ticketing.redis.namespace, Event:*]".
            throw new SystemException(PlatformErrorCodes.CONFIGURATION_INVALID, null, NAMESPACE, namespace);
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("spring.data.redis.host", "localhost");
        defaults.put("spring.data.redis.port", 6379);
        defaults.put("spring.data.redis.username", namespace);
        defaults.put("spring.data.redis.client-name", namespace);
        defaults.put("spring.data.redis.connect-timeout", "2s");
        defaults.put("spring.data.redis.timeout", "1s");
        if (environment.matchesProfiles(LOCAL_PROFILE)) {
            defaults.put("spring.data.redis.password", namespace);
        }
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
