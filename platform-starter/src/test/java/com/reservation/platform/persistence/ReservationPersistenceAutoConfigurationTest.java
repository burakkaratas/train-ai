package com.reservation.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.platform.error.SystemException;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.Configuration;
import org.junit.jupiter.api.Test;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.Trigger;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * Partition bakımı yalnızca servis partition'lı bir tablo bildirince (ADR-0052): bean, günlük iş ve tetiği. Flyway
 * sahte: yalnızca şemanın sahibinin bağlantısını verir; gerçek veritabanıyla {@code MonthlyPartitionsIT}.
 */
class ReservationPersistenceAutoConfigurationTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ReservationPersistenceAutoConfiguration.class))
            .withBean(Flyway.class, ReservationPersistenceAutoConfigurationTest::flyway)
            .withPropertyValues("reservation.persistence.schema=booking");

    @Test
    void withoutPartitionedTablesOnlyTheMigrationsAreThere() {
        context.run(started -> {
            assertThat(started).hasSingleBean(FlywayMigrationStrategy.class);
            assertThat(started.getBean(FlywayMigrationStrategy.class)).isInstanceOf(PlatformMigrations.class);
            assertThat(started).doesNotHaveBean(MonthlyPartitions.class).doesNotHaveBean(JobDetail.class);
        });
    }

    @Test
    void aPartitionedTableBringsTheMaintenanceAndItsDailyJob() {
        context.withPropertyValues("reservation.persistence.partitions.tables.booking.months-ahead=2")
                .run(started -> {
                    assertThat(started).hasSingleBean(MonthlyPartitions.class);
                    assertThat(started.getBean(JobDetail.class).getKey().getName())
                            .isEqualTo(PartitionMaintenanceJob.NAME);
                    assertThat(started.getBean(Trigger.class).getJobKey().getName())
                            .isEqualTo(PartitionMaintenanceJob.NAME);
                });
    }

    /** Flyway kapalı (AOT cache eğitim koşusu, ADR-0067): Flyway bean'i yok, bakım ve işi de yok; açılış düşmez. */
    @Test
    void withoutFlywayThereIsNoMaintenance() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReservationPersistenceAutoConfiguration.class))
                .withPropertyValues(
                        "reservation.persistence.schema=booking",
                        "reservation.persistence.partitions.tables.booking.months-ahead=2",
                        "spring.flyway.enabled=false")
                .run(started -> assertThat(started)
                        .hasNotFailed()
                        .doesNotHaveBean(MonthlyPartitions.class)
                        .doesNotHaveBean(JobDetail.class));
    }

    @Test
    void aTableNameThatIsNotAnIdentifierStopsTheStart() {
        context.withPropertyValues("reservation.persistence.partitions.tables.[Booking].months-ahead=2")
                .run(started -> assertThat(started).getFailure().rootCause().isInstanceOf(SystemException.class));
    }

    @Test
    void theJobOpensTheMissingMonths() {
        MonthlyPartitions partitions = mock(MonthlyPartitions.class);

        new PartitionMaintenanceJob(partitions).execute(mock(JobExecutionContext.class));

        verify(partitions).ensure();
    }

    private static Flyway flyway() {
        Flyway flyway = mock(Flyway.class);
        Configuration configuration = mock(Configuration.class);
        when(configuration.getDataSource()).thenReturn(mock(DataSource.class));
        when(flyway.getConfiguration()).thenReturn(configuration);
        return flyway;
    }
}
