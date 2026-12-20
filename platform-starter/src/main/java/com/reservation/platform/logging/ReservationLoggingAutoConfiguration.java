package com.reservation.platform.logging;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;

/**
 * Loglama standardının çalışma zamanı parçası (ADR-0060). Biçim varsayılanları
 * {@link LoggingDefaultsEnvironmentPostProcessor}'da, hassas anahtar maskesi {@code spring.factories}'te
 * ({@link SensitiveKeysJsonMembersCustomizer}); burada yalnızca erişim logu.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public final class ReservationLoggingAutoConfiguration {

    /**
     * Erişim satırı (gateway: {@code reservation.logging.access-log=true}). Gözlem filtresinden
     * ({@code HIGHEST_PRECEDENCE + 1}) hemen sonra: satır yazılırken iz MDC'dedir, süre isteğin tamamına yakındır.
     */
    @Bean
    @ConditionalOnBooleanProperty("reservation.logging.access-log")
    FilterRegistrationBean<AccessLogFilter> reservationAccessLogFilter(Environment environment) {
        var registration = new FilterRegistrationBean<>(
                new AccessLogFilter(environment.getProperty("management.endpoints.web.base-path", "/actuator")));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
        return registration;
    }
}
