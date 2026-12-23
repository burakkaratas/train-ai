package com.reservation.gateway;

import com.reservation.platform.client.ServiceClientResilienceProperties;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Gateway'in rota filtreleri ({@link GatewayFilterFunctions}) ve proxy'nin devre kesicileri (ADR-0077). */
@Configuration(proxyBeanMethods = false)
class GatewayFilterConfiguration {

    @Bean
    GatewayFilterFunctions.FilterSupplier gatewayFilterFunctions() {
        return new GatewayFilterFunctions.FilterSupplier();
    }

    /** Devrelerin ayarı servisler arası çağrınınki ({@code reservation.client.circuit-breaker.*}). */
    @Bean
    ProxyCircuitBreakers proxyCircuitBreakers(
            ReservationCircuitBreakers breakers, ServiceClientResilienceProperties properties) {
        return new ProxyCircuitBreakers(breakers, properties.circuitBreaker());
    }
}
