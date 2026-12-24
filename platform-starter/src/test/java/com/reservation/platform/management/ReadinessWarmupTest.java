package com.reservation.platform.management;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.security.ReservationLogin;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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

    /**
     * Giriş modunda (ADR-0089) servis token'ı istenmez: oradaki yönetici kullanıcının isteğine bağlıdır, ısınmanın iş
     * parçasında istek yoktur ve sorulsa hata atardı.
     */
    @Test
    void theLoginModeAsksForNoServiceToken() throws InterruptedException {
        var asked = new AtomicInteger();
        OAuth2AuthorizedClientManager manager = request -> {
            asked.incrementAndGet();
            return null;
        };
        var beans = new StaticListableBeanFactory();
        beans.addBean("manager", manager);
        var environment = new MockEnvironment()
                .withProperty(ReservationLogin.MODE_PROPERTY, ReservationLogin.MODE)
                .withProperty(ReadinessWarmup.REQUESTS, "0");
        var warmup = new ReadinessWarmup(beans.getBeanProvider(OAuth2AuthorizedClientManager.class), environment);

        warmup.run(new DefaultApplicationArguments());

        assertThat(asked).hasValue(0);
        assertThat(warmup.result().tokenObtained()).isFalse();
    }

    /** Uç, uygulamanın yolunun altında; Actuator ayrı porttaysa o portun yolunun altında. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "                       |             |                   | /actuator/health/readiness",
                "server.servlet.context-path=/backoffice |   |             | /backoffice/actuator/health/readiness",
                "server.servlet.context-path=/backoffice | local.management.port=9090 | | /actuator/health/readiness",
                "local.management.port=9090 | management.server.base-path=/manage | | /manage/actuator/health/readiness",
                "management.endpoints.web.base-path=/ops |  |                   | /ops/health/readiness",
            })
    void theReadinessPathFollowsTheApplicationsPath(
            @Nullable String first, @Nullable String second, @Nullable String third, String expected) {
        var environment = new MockEnvironment();
        for (@Nullable String pair : new @Nullable String[] {first, second, third}) {
            if (pair != null) {
                environment.setProperty(pair.substring(0, pair.indexOf('=')), pair.substring(pair.indexOf('=') + 1));
            }
        }
        var warmup = new ReadinessWarmup(
                new StaticListableBeanFactory().getBeanProvider(OAuth2AuthorizedClientManager.class), environment);

        assertThat(warmup.readinessPath()).isEqualTo(expected);
    }
}
