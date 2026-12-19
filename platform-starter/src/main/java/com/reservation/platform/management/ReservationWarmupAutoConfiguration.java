package com.reservation.platform.management;

import com.reservation.platform.client.ReservationServiceClientAutoConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;

/**
 * Her serviste readiness'tan önce ısınma (ADR-0051). Kapatmak: {@code reservation.warmup.enabled=false}.
 *
 * @see ReadinessWarmup
 */
@AutoConfiguration(after = ReservationServiceClientAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBooleanProperty(name = "reservation.warmup.enabled", matchIfMissing = true)
public final class ReservationWarmupAutoConfiguration {

    @Bean
    ReadinessWarmup reservationReadinessWarmup(
            ObjectProvider<OAuth2AuthorizedClientManager> clients, Environment environment) {
        return new ReadinessWarmup(clients, environment);
    }
}
