package com.reservation.notification.adapter.in.scheduling;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.notification.application.port.out.ProcessedEvents;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.quartz.JobExecutionContext;

/** İşlenen olayların kaydı saklama süresinden sonra silinir; süre yeniden denemenin ve yeniden yayının penceresini aşar. */
class ProcessedEventPurgeJobTest {

    private static final Instant NOW = Instant.parse("2026-12-21T03:00:00Z");

    @Test
    void recordsOlderThanTheRetentionArePurged() {
        ProcessedEvents processed = mock(ProcessedEvents.class);
        when(processed.purgeBefore(NOW.minus(Duration.ofDays(8)))).thenReturn(3);

        new ProcessedEventPurgeJob(processed, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofDays(8))
                .execute(mock(JobExecutionContext.class));

        verify(processed).purgeBefore(Instant.parse("2026-12-13T03:00:00Z"));
    }

    @Test
    void nothingToPurgeIsNotAnError() {
        ProcessedEvents processed = mock(ProcessedEvents.class);

        new ProcessedEventPurgeJob(processed, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofDays(1)).purge();

        verify(processed).purgeBefore(Instant.parse("2026-12-20T03:00:00Z"));
    }
}
