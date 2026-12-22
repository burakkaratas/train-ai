package com.reservation.platform.outbox;

import com.reservation.platform.messaging.KafkaPublishCircuit;
import com.reservation.platform.messaging.ReservationKafkaAutoConfiguration;
import com.reservation.platform.scheduling.ScheduledJobs;
import io.opentelemetry.api.OpenTelemetry;
import org.apache.avro.specific.SpecificRecord;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.Trigger;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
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
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactional Outbox (ADR-0075): veritabanı ve Kafka olan serviste {@link Outbox}, yayınlayıcı ve temizlik işi.
 * Tablo platformun migration'ı ({@code V4__create_outbox_event.sql}).
 */
@AutoConfiguration(
        after = {JdbcClientAutoConfiguration.class, ReservationKafkaAutoConfiguration.class},
        afterName = {
            "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration"
        },
        beforeName = "org.springframework.boot.quartz.autoconfigure.QuartzAutoConfiguration")
@ConditionalOnClass({JdbcClient.class, KafkaTemplate.class, SpecificRecord.class})
@ConditionalOnProperty({"reservation.persistence.schema", ReservationOutboxAutoConfiguration.SERVICE})
@ConditionalOnBean({JdbcClient.class, KafkaTemplate.class, KafkaPublishCircuit.class, PlatformTransactionManager.class})
@EnableConfigurationProperties(OutboxProperties.class)
public final class ReservationOutboxAutoConfiguration {

    /** Servisin adı (Kafka istemci adı); yayınlayıcının kilit anahtarı bundan türer. */
    static final String SERVICE = "reservation.kafka.client-id";

    @Bean
    OutboxMetrics reservationOutboxMetrics(OpenTelemetry openTelemetry, JdbcClient jdbc) {
        return new OutboxMetrics(openTelemetry, jdbc);
    }

    @Bean
    OutboxRelay reservationOutboxRelay(
            JdbcClient jdbc,
            PlatformTransactionManager transactions,
            KafkaTemplate<Object, Object> kafka,
            KafkaPublishCircuit circuit,
            OpenTelemetry openTelemetry,
            OutboxProperties properties,
            OutboxMetrics metrics,
            @Value("${" + SERVICE + "}") String service) {
        return new OutboxRelay(
                jdbc,
                new TransactionTemplate(transactions),
                kafka,
                circuit,
                openTelemetry.getPropagators().getTextMapPropagator(),
                properties,
                metrics,
                service);
    }

    @Bean
    @ConditionalOnMissingBean
    Outbox reservationOutbox(JdbcClient jdbc, OpenTelemetry openTelemetry, OutboxRelay relay) {
        return new JdbcOutbox(jdbc, openTelemetry.getPropagators().getTextMapPropagator(), relay::wake);
    }

    /** Temizlik işi: Quartz classpath'teyse (veritabanı olan her serviste build-logic getirir). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(Scheduler.class)
    static class Purge {

        @Bean
        JobDetail reservationOutboxPurge() {
            return ScheduledJobs.recurringJob(OutboxPurgeJob.class, OutboxPurgeJob.NAME);
        }

        @Bean
        Trigger reservationOutboxPurgeTrigger(
                @Qualifier("reservationOutboxPurge") JobDetail purge, OutboxProperties properties) {
            return ScheduledJobs.every(purge, properties.purgeInterval());
        }
    }
}
