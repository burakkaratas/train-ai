package com.reservation.platform.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.quartz.CronTrigger;
import org.quartz.Job;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;
import org.quartz.SimpleTrigger;
import org.quartz.TriggerKey;

/** İki iş türü, iki misfire kuralı (ADR-0044). */
class ScheduledJobsTest {

    static final class Noop implements Job {

        @Override
        public void execute(JobExecutionContext context) {}
    }

    @Test
    void aRecurringJobIsDurableAndNotRecovered() {
        JobDetail job = ScheduledJobs.recurringJob(Noop.class, "purge");

        assertThat(job.getKey()).isEqualTo(JobKey.jobKey("purge", ScheduledJobs.RECURRING));
        assertThat(job.getJobClass()).isEqualTo(Noop.class);
        assertThat(job.isDurable()).isTrue();
        assertThat(job.requestsRecovery()).isFalse();
    }

    /** Kaçan turlar arka arkaya çalışmaz: sonraki tur beklenir. İlk tur bir aralık sonra. */
    @Test
    void aRecurringTriggerWaitsForTheNextRoundAfterAMisfire() {
        JobDetail job = ScheduledJobs.recurringJob(Noop.class, "purge");
        Instant before = Instant.now();

        SimpleTrigger trigger = ScheduledJobs.every(job, Duration.ofMinutes(5));

        assertThat(trigger.getJobKey()).isEqualTo(job.getKey());
        assertThat(trigger.getKey()).isEqualTo(TriggerKey.triggerKey("purge", ScheduledJobs.RECURRING));
        assertThat(trigger.getRepeatInterval()).isEqualTo(Duration.ofMinutes(5).toMillis());
        assertThat(trigger.getRepeatCount()).isEqualTo(SimpleTrigger.REPEAT_INDEFINITELY);
        assertThat(trigger.getMisfireInstruction())
                .isEqualTo(SimpleTrigger.MISFIRE_INSTRUCTION_RESCHEDULE_NEXT_WITH_REMAINING_COUNT);
        assertThat(trigger.getStartTime())
                .isBetween(
                        Date.from(before.plus(Duration.ofMinutes(5))),
                        Date.from(Instant.now().plus(Duration.ofMinutes(5))));
    }

    /** Günlük tetik (ADR-0087): saat UTC'de, sonraki tur ertesi gün aynı saat; kaçırılan tur bir kez çalışır. */
    @Test
    void aDailyTriggerFiresAtTheSameUtcTimeEveryDay() {
        JobDetail job = ScheduledJobs.recurringJob(Noop.class, "reconciliation");

        CronTrigger trigger = ScheduledJobs.dailyAt(job, LocalTime.of(3, 15));

        assertThat(trigger.getJobKey()).isEqualTo(job.getKey());
        assertThat(trigger.getKey()).isEqualTo(TriggerKey.triggerKey("reconciliation", ScheduledJobs.RECURRING));
        assertThat(trigger.getTimeZone().toZoneId().normalized()).isEqualTo(ZoneOffset.UTC);
        assertThat(trigger.getMisfireInstruction()).isEqualTo(CronTrigger.MISFIRE_INSTRUCTION_FIRE_ONCE_NOW);
        // Tetikleyici "şimdi" başlar: ilk tur başlangıçtan sonraki ilk 03:15 UTC, sonrakiler tam bir gün arayla.
        Instant start = trigger.getStartTime().toInstant();
        Instant first = trigger.getFireTimeAfter(trigger.getStartTime()).toInstant();
        assertThat(first.atZone(ZoneOffset.UTC).toLocalTime()).isEqualTo(LocalTime.of(3, 15));
        assertThat(first).isAfter(start).isBefore(start.plus(Duration.ofDays(1)));
        assertThat(trigger.getFireTimeAfter(Date.from(first)).toInstant()).isEqualTo(first.plus(Duration.ofDays(1)));
    }

    @Test
    void anOnDemandJobIsDurableAndRecovered() {

        JobKey key = JobKey.jobKey("booking-expiry", "booking");

        JobDetail job = ScheduledJobs.onDemandJob(Noop.class, key);

        assertThat(job.getKey()).isEqualTo(key);
        assertThat(job.isDurable()).isTrue();
        assertThat(job.requestsRecovery()).isTrue();
    }

    /** Kaçırılan tek seferlik tetik hemen çalışır; o anı kaçırmak işi hiç yapmamak olurdu. */
    @Test
    void aOneShotTriggerFiresNowAfterAMisfire() {
        JobKey job = JobKey.jobKey("booking-expiry", "booking");
        TriggerKey key = TriggerKey.triggerKey("b-1", "booking-expiry");
        Instant at = Instant.parse("2026-12-18T10:15:00Z");

        SimpleTrigger trigger = ScheduledJobs.once(job, key, at);

        assertThat(trigger.getJobKey()).isEqualTo(job);
        assertThat(trigger.getKey()).isEqualTo(key);
        assertThat(trigger.getStartTime()).isEqualTo(Date.from(at));
        assertThat(trigger.getRepeatCount()).isZero();
        assertThat(trigger.getMisfireInstruction()).isEqualTo(SimpleTrigger.MISFIRE_INSTRUCTION_FIRE_NOW);
        assertThat(trigger.getJobDataMap().getString(ScheduledJobs.ENTITY)).isEqualTo("b-1");
    }
}
