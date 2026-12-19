package com.reservation.platform.management;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.ClassUtils;

/**
 * Actuator'ın web'e açılan uçları (ADR-0045) ve Kubernetes probe grupları (ADR-0050). Beş projede aynı; servisin
 * {@code application.yaml}'ı ya da ortam değişkeni ({@code MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE}) her zaman üstün
 * gelir ({@code addLast}).
 *
 * <ul>
 *   <li><b>Profilsiz, {@code prod}, {@code test}:</b> yalnızca {@code health} ve {@code info}. Bu ikisi token istemez
 *       (orkestratörün yoklaması, ADR-0013); başka bir uç açılmaz.
 *   <li><b>{@code dev}:</b> geliştirmeye yarayanlar da: {@code metrics}, {@code loggers} (log düzeyini çalışırken
 *       değiştirmek), {@code env} ve {@code configprops} (ayarın nereden geldiği; değerler maskeli),
 *       {@code quartz} ve {@code scheduledtasks} (tetikler ve işler, ADR-0044). Hepsi token ister. {@code heapdump}
 *       ve {@code threaddump} açılmaz: belleğin dökümü sırları ve kişisel verileri taşır.
 *   <li><b>Probe grupları her ortamda</b> ({@code /actuator/health/liveness}, {@code /readiness}): Spring Boot onları
 *       yalnızca Kubernetes'te kendiliğinden açar; burada her yerde açık, compose'da ve testte aynı adresler sınanır.
 *       Liveness'ta dış bağımlılık yok: veritabanı düşünce kopyalar yeniden başlatılmaz. Readiness'ta veritabanı var
 *       (veritabanı olan serviste): onsuz servis iş yapamaz, trafik başka kopyaya gider. Redis yok: Redis kapalıyken
 *       servis Redis'siz yolla çalışır (ADR-0032), hazır kalır.
 * </ul>
 */
public final class ManagementDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationManagementDefaults";
    static final String EXPOSURE = "management.endpoints.web.exposure.include";
    static final String PUBLIC_ENDPOINTS = "health,info";
    static final String DEV_ENDPOINTS = PUBLIC_ENDPOINTS + ",metrics,loggers,env,configprops,quartz,scheduledtasks";
    static final String PROBES = "management.endpoint.health.probes.enabled";
    static final String READINESS = "management.endpoint.health.group.readiness.include";
    static final String READINESS_WITH_DATABASE = "readinessState,db";
    static final String DATABASE_HEALTH = "org.springframework.boot.jdbc.health.DataSourceHealthIndicator";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        boolean database = ClassUtils.isPresent(DATABASE_HEALTH, application.getClassLoader());
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults(environment, database)));
    }

    static Map<String, Object> defaults(ConfigurableEnvironment environment, boolean database) {
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put(EXPOSURE, ReservationProfiles.isDev(environment) ? DEV_ENDPOINTS : PUBLIC_ENDPOINTS);
        defaults.put(PROBES, true);
        // Gateway'de veritabanı yok: olmayan bir gösterge gruba yazılırsa Spring Boot açılışta durur.
        if (database) {
            defaults.put(READINESS, READINESS_WITH_DATABASE);
        }
        return defaults;
    }
}
