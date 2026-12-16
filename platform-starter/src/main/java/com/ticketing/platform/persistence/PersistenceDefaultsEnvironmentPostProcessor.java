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
 * Veritabanı bağlantısının, Flyway'in ve JPA'nın varsayılanları (ADR-0022 - ADR-0025, ADR-0028): tek veritabanı ({@code ticketing}),
 * servis başına bir şema ve iki rol. Servis yalnızca şemasının adını verir:
 *
 * <pre>{@code
 * ticketing:
 *   persistence:
 *     schema: event
 * }</pre>
 *
 * <p>Gerisi buradan gelir:
 *
 * <ul>
 *   <li><b>Uygulama</b> {@code event} rolüyle bağlanır: yalnızca veri okur ve yazar.
 *   <li><b>Flyway</b> {@code event_owner} rolüyle, kendi bağlantısıyla bağlanır: şemanın sahibidir, tabloları o açar.
 *       Migration'lar {@code classpath:db/migration}'dan okunur.
 *   <li>Adres ({@code localhost:5432/ticketing}, docker compose) ikisi için aynıdır.
 *   <li><b>JPA</b> (ADR-0024): Hibernate şemayı değiştirmez, yalnızca entity'lerin tabloya uyduğunu denetler
 *       ({@code ddl-auto=validate}); open-in-view kapalıdır. Koleksiyon fetch join'i ile sayfalama bellekte yapılmaz,
 *       hata verir (ADR-0025).
 *   <li><b>Satır kilidi</b> en çok 5 saniye beklenir, sonra hata ve 409 (ADR-0028).
 * </ul>
 *
 * <p>Rolleri ve şemayı {@code postgres/init/10-service-schemas.sh} açar.
 *
 * <p><b>Parolalar yalnızca {@code local} profilinde</b> varsayılanlı (rolün adı, compose'daki gibi). Üretimde
 * {@code SPRING_DATASOURCE_PASSWORD} ve {@code SPRING_FLYWAY_PASSWORD} verilmezse bağlantı açılmaz; bilinen bir parolayla
 * açılmasından iyidir.
 *
 * <p>Şema yoksa (gateway) hiçbir şey eklenmez. Kaynak <b>en düşük önceliğe</b> eklenir: servisin
 * {@code application.yaml}'ı ve ortam değişkenleri her zaman üstün gelir.
 */
public final class PersistenceDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "ticketingPersistenceDefaults";
    static final String SCHEMA = "ticketing.persistence.schema";
    static final String LOCAL_PROFILE = "local";
    static final String DEFAULT_URL = "jdbc:postgresql://localhost:5432/ticketing";
    static final String OWNER_SUFFIX = "_owner";

    /** Satır kilidini beklemenin üst sınırı, milisaniye (ADR-0028). */
    static final int LOCK_TIMEOUT_MILLIS = 5000;

    /**
     * Platformun Flyway callback'leri ({@code afterMigrate.sql}). Servisin migration'larıyla aynı yerde olsaydı her
     * servise kopyalanması gerekirdi.
     */
    static final String PLATFORM_CALLBACKS = "classpath:com/ticketing/platform/persistence/flyway";

    /**
     * Şema adı aynı zamanda rol adı ve SQL tanımlayıcısıdır: küçük harf, rakam, alt çizgi. Tırnak gerektiren ad
     * (büyük harf, tire) PostgreSQL'de tırnaksız yazılınca başka bir adı gösterir. PostgreSQL adları en çok 63 bayt;
     * sahip rolü {@code _owner} eki aldığı için şema en çok 57 karakter.
     */
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z][a-z0-9_]{0,56}");

    /** Sahip rolünün adı: {@code event} şemasının sahibi {@code event_owner}. */
    public static String ownerOf(String schema) {
        return schema + OWNER_SUFFIX;
    }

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
        String owner = ownerOf(schema);
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("spring.datasource.url", DEFAULT_URL);
        defaults.put("spring.datasource.username", schema);
        // Her bağlantı şemayla açılır (PostgreSQL'de search_path). Rolün kendi varsayılanı da aynı (hazırlık betiği);
        // burada da olması, rolün ayarı unutulmuş bir veritabanında tabloların public'e gitmesini önler.
        defaults.put("spring.datasource.hikari.schema", schema);
        // Havuzun adı loglarda ve metriklerde (hikaricp_connections{pool="event"}) görünür.
        defaults.put("spring.datasource.hikari.pool-name", schema);

        // Flyway'in kullanıcısı verilince Boot ona ayrı bir bağlantı açar; adres verilmezse spring.datasource.url.
        defaults.put("spring.flyway.user", owner);
        defaults.put("spring.flyway.default-schema", schema);
        // Şemayı hazırlık betiği açar; sahip rolünün veritabanında CREATE yetkisi zaten yok.
        defaults.put("spring.flyway.create-schemas", false);
        defaults.put("spring.flyway.locations", "classpath:db/migration," + PLATFORM_CALLBACKS);
        // Adı kurala uymayan dosya (V1_create.sql: tek alt çizgi) sessizce atlanmaz, uygulama açılmaz.
        defaults.put("spring.flyway.validate-migration-naming", true);
        // Migration'larda ${application_role}: uygulamanın rolü (ör. GRANT için). afterMigrate.sql de kullanır.
        // Köşeli parantez: Boot, Map anahtarındaki alt çizgiyi parantezsiz yazılınca siler.
        defaults.put("spring.flyway.placeholders[application_role]", schema);

        // JPA (ADR-0024). Tabloları Flyway açar; Hibernate yalnızca entity'lerin tabloya uyduğunu denetler, uymazsa
        // uygulama açılmaz. "update" ya da "create" şemayı Flyway'in bilmediği biçimde değiştirirdi; uygulama
        // rolünün buna yetkisi de yok (ADR-0023).
        defaults.put("spring.jpa.hibernate.ddl-auto", "validate");
        // Açık bırakılırsa (Boot'un varsayılanı) bağlantı ve persistence context HTTP yanıtı yazılana kadar tutulur;
        // controller'da tembel (lazy) yükleme sessizce sorgu atar. Kapalı: veri işlem içinde, use case'te okunur.
        defaults.put("spring.jpa.open-in-view", false);
        // Koleksiyon fetch join'i ile sayfalama (ADR-0025): SQL'de LIMIT yazılamaz, Hibernate tüm satırları
        // okuyup sayfayı bellekte keser, yalnızca uyarı loglar. Açık: böyle bir sorgu hata verir, sessizce yavaşlamaz.
        defaults.put("spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch", true);
        // Satır kilidi (ADR-0028): PostgreSQL'in varsayılanı sonsuz beklemektir (lock_timeout = 0). Kilidi tutan işlem
        // takılırsa bekleyen istekler bağlantı havuzunu tüketir. 5 saniyede alınamayan kilit hata verir, yanıt 409.
        defaults.put("spring.jpa.properties.jakarta.persistence.lock.timeout", LOCK_TIMEOUT_MILLIS);

        if (environment.matchesProfiles(LOCAL_PROFILE)) {
            defaults.put("spring.datasource.password", schema);
            defaults.put("spring.flyway.password", owner);
        }
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
