package com.reservation.platform.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.Scheduled;

/** {@code @Scheduled} metodu servis hiçbir şey yazmadan çalışır; ayarla kapatılır (ADR-0037). */
class ReservationSchedulingAutoConfigurationTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ReservationSchedulingAutoConfiguration.class, TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(Job.class);

    @Test
    void aScheduledMethodRuns() {
        context.run(
                started -> assertThat(started.getBean(Ticker.class).ticks.await(WAIT.toMillis(), TimeUnit.MILLISECONDS))
                        .as("iş birkaç kez çalıştı")
                        .isTrue());
    }

    @Test
    void schedulingCanBeTurnedOff() {
        context.withPropertyValues("reservation.scheduling.enabled=false").run(started -> {
            Thread.sleep(200);
            assertThat(started.getBean(Ticker.class).ticks.getCount()).isEqualTo(3);
        });
    }

    static final class Ticker {

        final CountDownLatch ticks = new CountDownLatch(3);

        @Scheduled(fixedDelay = 10)
        void tick() {
            ticks.countDown();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class Job {

        @Bean
        Ticker ticker() {
            return new Ticker();
        }
    }
}
