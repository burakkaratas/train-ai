package com.ticketing.platform.persistence;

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
 * Veritabanı bağlantısının varsayılanları (ADR-0022): tek veritabanı ({@code ticketing}), servis başına bir rol ve o
 * role ait bir şema. Servis yalnızca şemasının adını verir:
 *
 * <pre>{@code
 * ticketing:
 *   persistence:
 *     schema: event
 * }</pre>
 *
 * <p>Gerisi buradan gelir: adres ({@code localhost:5432/ticketing}, docker compose), kullanıcı (şemanın adı) ve
 * bağlantının şeması (HikariCP {@code schema}). Rol ve şemayı {@code postgres/init/10-service-schemas.sh} açar.
 *
 * <p><b>Parola yalnızca {@code local} profilinde</b> varsayılanlı (şemanın adı, compose'daki gibi). Üretimde
 * {@code SPRING_DATASOURCE_PASSWORD} verilmezse bağlantı açılmaz; bilinen bir parolayla açılmasından iyidir.
 *
 * <p>Şema yoksa (gateway) hiçbir şey eklenmez. Kaynak <b>en düşük önceliğe</b> eklenir: servisin
 * {@code application.yaml}'ı ve ortam değişkenleri ({@code SPRING_DATASOURCE_URL}, ...) her zaman üstün gelir.
 */
public final class PersistenceDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "ticketingPersistenceDefaults";
    static final String SCHEMA = "ticketing.persistence.schema";
    static final String LOCAL_PROFILE = "local";
    static final String DEFAULT_URL = "jdbc:postgresql://localhost:5432/ticketing";

    /**
     * Şema adı aynı zamanda rol adı ve SQL tanımlayıcısıdır: küçük harf, rakam, alt çizgi. Tırnak gerektiren ad
     * (büyük harf, tire) PostgreSQL'de tırnaksız yazılınca başka bir adı gösterir.
     */
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]{0,62}");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String schema = environment.getProperty(SCHEMA);
        if (schema == null) {
            return;
        }
        if (!IDENTIFIER.matcher(schema).matches()) {
            // Uygulama açılmaz; log satırı: "PLT-SYS-0003 [ticketing.persistence.schema, Event-Service]".
            throw new SystemException(PlatformErrorCodes.CONFIGURATION_INVALID, null, SCHEMA, schema);
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("spring.datasource.url", DEFAULT_URL);
        defaults.put("spring.datasource.username", schema);
        // Her bağlantı şemayla açılır (PostgreSQL'de search_path). Rolün kendi varsayılanı da aynı (hazırlık betiği);
        // burada da olması, rolün ayarı unutulmuş bir veritabanında tabloların public'e gitmesini önler.
        defaults.put("spring.datasource.hikari.schema", schema);
        // Havuzun adı loglarda ve metriklerde (hikaricp_connections{pool="event"}) görünür.
        defaults.put("spring.datasource.hikari.pool-name", schema);
        if (environment.matchesProfiles(LOCAL_PROFILE)) {
            defaults.put("spring.datasource.password", schema);
        }
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
