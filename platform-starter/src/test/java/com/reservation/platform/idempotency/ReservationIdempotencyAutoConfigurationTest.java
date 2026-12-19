package com.reservation.platform.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.SimpleTrigger;
import org.quartz.Trigger;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tekrarlanabilir isteklerin bean'i ve temizlik işi (ADR-0047, ADR-0044) yalnızca veritabanı olan serviste.
 * Veritabanı sahte: bean'lerin kurulması SQL çalıştırmaz. Gerçek tabloyla {@code IdempotentRequestsIT}.
 */
class ReservationIdempotencyAutoConfigurationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ReservationIdempotencyAutoConfiguration.class))
            .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
            .withBean(JsonMapper.class, () -> JsonMapper.builder().build());

    @Test
    void aServiceWithADatabaseGetsTheRequestsAndAnHourlyPurge() {
        context.withPropertyValues("reservation.persistence.schema=payment").run(started -> {
            assertThat(started).hasSingleBean(IdempotentRequests.class);
            assertThat(started.getBean(IdempotencyProperties.class).retention()).isEqualTo(Duration.ofHours(24));
            assertThat(started.getBean(JobDetail.class).getKey().getName()).isEqualTo(IdempotentRequestPurgeJob.NAME);
            assertThat(started.getBean(JobDetail.class).getKey().getGroup()).isEqualTo(ScheduledJobs.RECURRING);
            assertThat(started.getBean(Trigger.class))
                    .isInstanceOfSatisfying(
                            SimpleTrigger.class,
                            trigger -> assertThat(trigger.getRepeatInterval())
                                    .isEqualTo(Duration.ofHours(1).toMillis()));
        });
    }

    @Test
    void theRetentionAndThePurgeIntervalAreSettings() {
        context.withPropertyValues(
                        "reservation.persistence.schema=payment",
                        "reservation.idempotency.retention=2h",
                        "reservation.idempotency.purge-interval=15m")
                .run(started -> {
                    assertThat(started.getBean(IdempotencyProperties.class).retention())
                            .isEqualTo(Duration.ofHours(2));
                    assertThat(started.getBean(Trigger.class))
                            .isInstanceOfSatisfying(
                                    SimpleTrigger.class,
                                    trigger -> assertThat(trigger.getRepeatInterval())
                                            .isEqualTo(Duration.ofMinutes(15).toMillis()));
                });
    }

    /** Gateway'de şema yok: ne bean ne iş. */
    @Test
    void withoutASchemaNothingIsThere() {
        context.run(started ->
                assertThat(started).doesNotHaveBean(IdempotentRequests.class).doesNotHaveBean(JobDetail.class));
    }

    /** İş yalnızca temizliği çağırır; silinen satır olsa da olmasa da hata vermez. */
    @Test
    void theJobPurgesTheExpiredRequests() {
        IdempotentRequests requests = mock(IdempotentRequests.class);
        when(requests.purge()).thenReturn(3, 0);
        IdempotentRequestPurgeJob job = new IdempotentRequestPurgeJob(requests);

        job.execute(mock(JobExecutionContext.class));
        job.execute(mock(JobExecutionContext.class));

        verify(requests, times(2)).purge();
    }
}
