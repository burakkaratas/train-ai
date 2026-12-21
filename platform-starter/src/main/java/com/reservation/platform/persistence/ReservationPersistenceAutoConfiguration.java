package com.reservation.platform.persistence;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Clock;
import java.util.Map;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.Trigger;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Veritabanı olan serviste platformun migration'ları (ADR-0026): {@link PlatformMigrations}. Şeması olmayan projede
 * (gateway) ve Flyway'siz classpath'te devreye girmez.
 *
 * <p>Servis partition'lı bir tablo bildirdiyse ({@code reservation.persistence.partitions.tables}, ADR-0052) aylık
 * partition'ların bakımı da buradan: göçlerden hemen sonra ve her gün bir Quartz işiyle ({@link MonthlyPartitions}).
 * Flyway kapalıysa ({@code spring.flyway.enabled=false}: AOT cache eğitim koşusu, ADR-0067) bakım da yok: şemanın
 * sahibinin bağlantısı Flyway'inkidir, Flyway bean'i yokken bakım bean'i açılışı düşürürdü (booking imajı alınamadı).
 *
 * <p>{@code @DataJpaTest} gibi dilim testlerine de eklenir
 * ({@code META-INF/spring/...AutoConfigureDataJpa.imports}): dilim testindeki şema uygulamanınkiyle aynıdır.
 */
@AutoConfiguration(
        before = FlywayAutoConfiguration.class,
        beforeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
@ConditionalOnClass(Flyway.class)
@ConditionalOnProperty(PersistenceDefaultsEnvironmentPostProcessor.SCHEMA)
@EnableConfigurationProperties(PartitionProperties.class)
public final class ReservationPersistenceAutoConfiguration {

    static final String TABLES = "reservation.persistence.partitions.tables";

    @Bean
    FlywayMigrationStrategy reservationPlatformMigrations(ObjectProvider<MonthlyPartitions> partitions) {
        return new PlatformMigrations(partitions);
    }

    /**
     * Şemanın sahibinin bağlantısı Flyway'inki: göçleri açan rol partition'ları da açar. Saat uygulamanınki (varsa):
     * kimlikleri üreten saatle aynı ay.
     */
    @Bean
    @Conditional(PartitionsConfigured.class)
    @ConditionalOnBooleanProperty(name = "spring.flyway.enabled", matchIfMissing = true)
    MonthlyPartitions reservationMonthlyPartitions(
            Flyway flyway, PartitionProperties properties, Environment environment, ObjectProvider<Clock> clock) {
        return new MonthlyPartitions(
                flyway.getConfiguration().getDataSource(),
                environment.getRequiredProperty(PersistenceDefaultsEnvironmentPostProcessor.SCHEMA),
                properties.tables().entrySet().stream()
                        .collect(Collectors.toMap(
                                Map.Entry::getKey, table -> table.getValue().monthsAhead())),
                clock.getIfUnique(Clock::systemUTC));
    }

    /** Günlük bakım işi: Quartz classpath'teyse (veritabanı olan her serviste build-logic getirir). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(Scheduler.class)
    @Conditional(PartitionsConfigured.class)
    @ConditionalOnBooleanProperty(name = "spring.flyway.enabled", matchIfMissing = true)
    static class Maintenance {

        @Bean
        JobDetail reservationPartitionMaintenance() {
            return ScheduledJobs.recurringJob(PartitionMaintenanceJob.class, PartitionMaintenanceJob.NAME);
        }

        @Bean
        Trigger reservationPartitionMaintenanceTrigger(
                @Qualifier("reservationPartitionMaintenance") JobDetail maintenance, PartitionProperties properties) {
            return ScheduledJobs.every(maintenance, properties.interval());
        }
    }

    /** Servis en az bir partition'lı tablo bildirmiş mi? */
    static final class PartitionsConfigured extends SpringBootCondition {

        @Override
        public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
            boolean configured = Binder.get(context.getEnvironment())
                    .bind(TABLES, Bindable.mapOf(String.class, Object.class))
                    .map(tables -> !tables.isEmpty())
                    .orElse(false);
            return configured
                    ? ConditionOutcome.match("partition'lı tablo var: " + TABLES)
                    : ConditionOutcome.noMatch("partition'lı tablo yok: " + TABLES);
        }
    }
}
