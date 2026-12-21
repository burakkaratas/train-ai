package com.reservation.platform.aot;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Her serviste açılışta AOT cache durumu loglanır (ADR-0067). */
@AutoConfiguration
public final class ReservationAotAutoConfiguration {

    @Bean
    AotCacheStatus reservationAotCacheStatus() {
        return new AotCacheStatus();
    }
}
