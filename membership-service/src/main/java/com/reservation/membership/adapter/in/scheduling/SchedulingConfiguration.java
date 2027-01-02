package com.reservation.membership.adapter.in.scheduling;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Duration;
import org.quartz.JobDetail;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** membership'in Quartz işleri (ADR-0044). */
@Configuration(proxyBeanMethods = false)
class SchedulingConfiguration {

    @Bean
    JobDetail membershipDeadline() {
        return ScheduledJobs.recurringJob(MembershipDeadlineJob.class, MembershipDeadlineJob.NAME);
    }

    @Bean
    Trigger membershipDeadlineTrigger(
            @Qualifier("membershipDeadline") JobDetail job,
            @Value("${membership.deadlines.interval:10s}") Duration interval) {
        return ScheduledJobs.every(job, interval);
    }

    @Bean
    JobDetail accountDeletion() {
        return ScheduledJobs.recurringJob(AccountDeletionJob.class, AccountDeletionJob.NAME);
    }

    @Bean
    Trigger accountDeletionTrigger(
            @Qualifier("accountDeletion") JobDetail job,
            @Value("${membership.account-deletion.interval:10s}") Duration interval) {
        return ScheduledJobs.every(job, interval);
    }
}
