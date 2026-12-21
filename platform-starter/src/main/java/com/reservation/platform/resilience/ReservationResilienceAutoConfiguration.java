package com.reservation.platform.resilience;

import io.opentelemetry.api.OpenTelemetry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Devre kesicilerin ortak kaydı ({@link ReservationCircuitBreakers}; ADR-0069, ADR-0070). Servisler arası çağrının
 * ve Redis'in autoconfig'leri devrelerini buradan kurar; OpenTelemetry yoksa (bazı testler) sayaçlar noop'tur.
 */
@AutoConfiguration(after = OpenTelemetrySdkAutoConfiguration.class)
public class ReservationResilienceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    ReservationCircuitBreakers reservationCircuitBreakers(ObjectProvider<OpenTelemetry> openTelemetry) {
        return new ReservationCircuitBreakers(openTelemetry.getIfAvailable(OpenTelemetry::noop));
    }
}
