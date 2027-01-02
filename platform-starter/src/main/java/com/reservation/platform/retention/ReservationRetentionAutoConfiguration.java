package com.reservation.platform.retention;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Clock;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.Trigger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.JdbcClientAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Saklama işi (ADR-0109): en az bir {@link RetentionRule} bildiren serviste. */
@AutoConfiguration(
        after = JdbcClientAutoConfiguration.class,
        beforeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
@ConditionalOnClass({JdbcClient.class, Scheduler.class})
@ConditionalOnBean({JdbcClient.class, RetentionRule.class})
@EnableConfigurationProperties(RetentionProperties.class)
public final class ReservationRetentionAutoConfiguration {

    @Bean
    RetentionPurge reservationRetention(
            JdbcClient jdbc,
            RetentionProperties properties,
            ObjectProvider<RetentionRule> rules,
            ObjectProvider<Clock> clock) {
        return new RetentionPurge(
                jdbc, properties, rules.orderedStream().toList(), clock.getIfUnique(Clock::systemUTC));
    }

    @Bean
    JobDetail reservationRetentionPurge() {
        return ScheduledJobs.recurringJob(RetentionPurgeJob.class, RetentionPurgeJob.NAME);
    }

    @Bean
    Trigger reservationRetentionPurgeTrigger(
            @Qualifier("reservationRetentionPurge") JobDetail purge, RetentionProperties properties) {
        return ScheduledJobs.dailyAt(purge, properties.at());
    }
}
