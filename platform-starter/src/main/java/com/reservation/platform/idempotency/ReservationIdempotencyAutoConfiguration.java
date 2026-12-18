package com.reservation.platform.idempotency;

import com.reservation.platform.scheduling.ScheduledJobs;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tekrarlanabilir istekler (ADR-0047), veritabanı olan her serviste: {@link IdempotentRequests} bean'i. Tablosu
 * ({@code idempotent_request}) platformun migration'larıyla her servisin şemasında açılır (ADR-0026). Süresi geçen
 * satırları Quartz'la tekrarlayan bir iş siler (ADR-0044, {@link IdempotentRequestPurgeJob}).
 */
@AutoConfiguration(
        after = JdbcClientAutoConfiguration.class,
        afterName = "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration",
        beforeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
@ConditionalOnClass(JdbcClient.class)
@ConditionalOnProperty("reservation.persistence.schema")
@EnableConfigurationProperties(IdempotencyProperties.class)
public final class ReservationIdempotencyAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean({JdbcClient.class, JsonMapper.class})
    IdempotentRequests reservationIdempotentRequests(
            JdbcClient jdbc, JsonMapper json, IdempotencyProperties properties) {
        return new IdempotentRequests(jdbc, json, properties.retention());
    }

    /** Temizlik işi: Quartz classpath'teyse (veritabanı olan her serviste build-logic getirir). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(Scheduler.class)
    @ConditionalOnBean({JdbcClient.class, JsonMapper.class})
    static class Purge {

        @Bean
        JobDetail reservationIdempotentRequestPurge() {
            return ScheduledJobs.recurringJob(IdempotentRequestPurgeJob.class, IdempotentRequestPurgeJob.NAME);
        }

        @Bean
        Trigger reservationIdempotentRequestPurgeTrigger(
                @Qualifier("reservationIdempotentRequestPurge") JobDetail purge, IdempotencyProperties properties) {
            return ScheduledJobs.every(purge, properties.purgeInterval());
        }
    }
}
