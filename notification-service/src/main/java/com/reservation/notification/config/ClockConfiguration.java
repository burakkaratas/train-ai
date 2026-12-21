package com.reservation.notification.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Uygulamanın saati. {@code Instant.now()} yerine enjekte edilen bir {@link Clock}: testler zamanı sabitleyebilir
 * ({@code Clock.fixed}) ve "gelecekte olmalı" gibi kurallar deterministik test edilir.
 */
@Configuration(proxyBeanMethods = false)
class ClockConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
