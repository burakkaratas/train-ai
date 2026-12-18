package com.reservation.platform.management;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Actuator'ın web'e açılan uçları (ADR-0045). Beş projede aynı; servisin {@code application.yaml}'ı ya da ortam
 * değişkeni ({@code MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE}) her zaman üstün gelir ({@code addLast}).
 *
 * <ul>
 *   <li><b>Profilsiz, {@code prod}, {@code test}:</b> yalnızca {@code health} ve {@code info}. Bu ikisi token istemez
 *       (orkestratörün yoklaması, ADR-0013); başka bir uç açılmaz.
 *   <li><b>{@code dev}:</b> geliştirmeye yarayanlar da: {@code metrics}, {@code loggers} (log düzeyini çalışırken
 *       değiştirmek), {@code env} ve {@code configprops} (ayarın nereden geldiği; değerler maskeli),
 *       {@code quartz} ve {@code scheduledtasks} (tetikler ve işler, ADR-0044). Hepsi token ister. {@code heapdump}
 *       ve {@code threaddump} açılmaz: belleğin dökümü sırları ve kişisel verileri taşır.
 * </ul>
 */
public final class ManagementDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationManagementDefaults";
    static final String EXPOSURE = "management.endpoints.web.exposure.include";
    static final String PUBLIC_ENDPOINTS = "health,info";
    static final String DEV_ENDPOINTS = PUBLIC_ENDPOINTS + ",metrics,loggers,env,configprops,quartz,scheduledtasks";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String exposed = ReservationProfiles.isDev(environment) ? DEV_ENDPOINTS : PUBLIC_ENDPOINTS;
        environment
                .getPropertySources()
                .addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, Map.of(EXPOSURE, exposed)));
    }
}
