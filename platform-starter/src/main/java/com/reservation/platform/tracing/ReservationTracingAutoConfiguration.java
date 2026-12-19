package com.reservation.platform.tracing;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;

/**
 * İzlerin servis tarafı (ADR-0056): izler kullanıcının isteklerini anlatır. Sağlık yoklamaları ve bir işin içinde
 * olmayan sorgular iz değil. Ayarlar {@link TracingDefaultsEnvironmentPostProcessor}'da.
 *
 * @see ActuatorObservationPredicate
 * @see DetachedQueryObservationPredicate
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public final class ReservationTracingAutoConfiguration {

    @Bean
    @ConditionalOnBooleanProperty(name = "reservation.tracing.actuator", havingValue = false, matchIfMissing = true)
    ObservationPredicate reservationActuatorObservationPredicate(Environment environment) {
        return new ActuatorObservationPredicate(
                environment.getProperty("management.endpoints.web.base-path", "/actuator"));
    }

    @Bean
    @ConditionalOnBooleanProperty(
            name = "reservation.tracing.detached-queries",
            havingValue = false,
            matchIfMissing = true)
    ObservationPredicate reservationDetachedQueryObservationPredicate() {
        return new DetachedQueryObservationPredicate();
    }
}
