package com.reservation.platform.management;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;

class ReadinessWarmupTest {

    /**
     * Yanıt vermeyen bir Keycloak readiness'ı süresinden fazla tutmaz (ADR-0051). Süre dolunca kapsam iptal edilir ve
     * takılan adım kesilir (Structured Concurrency, JEP 505; ADR-0065): ısınma arkada sürmez.
     */
    @Test
    void aHangingStepIsAbandonedAfterTheTimeout() throws InterruptedException {
        var interrupted = new CountDownLatch(1);
        OAuth2AuthorizedClientManager hanging = request -> {
            try {
                Thread.sleep(Duration.ofMinutes(1));
            } catch (InterruptedException e) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return null;
        };
        var beans = new StaticListableBeanFactory();
        beans.addBean("manager", hanging);
        var environment = new MockEnvironment().withProperty(ReadinessWarmup.TIMEOUT, "200ms");
        var warmup = new ReadinessWarmup(beans.getBeanProvider(OAuth2AuthorizedClientManager.class), environment);

        long start = System.nanoTime();
        warmup.run(new DefaultApplicationArguments());

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(warmup.result().timedOut()).isTrue();
        assertThat(interrupted.getCount()).as("takılan adım kesildi").isZero();
    }
}
