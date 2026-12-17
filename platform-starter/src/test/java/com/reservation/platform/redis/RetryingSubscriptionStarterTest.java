package com.reservation.platform.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

class RetryingSubscriptionStarterTest {

    private static final Duration RETRY = Duration.ofMillis(50);

    /**
     * Gerçek container, kimsenin dinlemediği bir porta bağlı: Spring Data Redis'in açılışta fırlattığı hata yakalanır.
     * Bu sınıf olmadan aynı {@code start()} uygulamanın açılışını kırıyordu (ADR-0033).
     */
    @Test
    void redisDownAtStartupDoesNotFailTheStart() throws Exception {
        LettuceConnectionFactory nowhere = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("localhost", 1),
                LettuceClientConfiguration.builder()
                        .commandTimeout(Duration.ofMillis(500))
                        .build());
        nowhere.afterPropertiesSet();
        nowhere.start();
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(nowhere);
        container.addMessageListener((message, pattern) -> {}, new ChannelTopic("inventory:errors:changed"));
        container.afterPropertiesSet();
        var starter = new RetryingSubscriptionStarter(container, RETRY, "test");
        try {
            assertThatNoException().isThrownBy(starter::start);

            assertThat(starter.isRunning()).isTrue();
            assertThat(starter.isSubscribed()).isFalse();
            assertThat(container.isAutoStartup()).isFalse();
        } finally {
            starter.stop();
            container.destroy();
            nowhere.destroy();
        }
        assertThat(starter.isRunning()).isFalse();
    }

    @Test
    void redisUpSubscribesBeforeStartReturns() {
        var container = new FlakyContainer(0);
        var starter = new RetryingSubscriptionStarter(container, RETRY, "test");

        starter.start();

        assertThat(starter.isSubscribed()).isTrue();
        assertThat(container.starts.get()).isEqualTo(1);
        starter.stop();
    }

    /** Redis sonradan gelir: arka plandaki deneme aboneliği kurar; her başarısız denemeden sonra container durdurulur. */
    @Test
    void retriesUntilRedisIsBack() {
        var container = new FlakyContainer(3);
        var starter = new RetryingSubscriptionStarter(container, RETRY, "test");

        starter.start();
        assertThat(starter.isSubscribed()).isFalse();

        awaitTrue(starter::isSubscribed);
        assertThat(container.starts.get()).isEqualTo(4);
        assertThat(container.stops.get()).isEqualTo(3);
        starter.stop();
    }

    @Test
    void stoppingEndsTheRetries() throws InterruptedException {
        var container = new FlakyContainer(Integer.MAX_VALUE);
        var starter = new RetryingSubscriptionStarter(container, RETRY, "test");
        starter.start();
        awaitTrue(() -> container.starts.get() >= 2);

        starter.stop();
        int starts = container.starts.get();
        Thread.sleep(RETRY.multipliedBy(4));

        assertThat(container.starts.get()).isEqualTo(starts);
        assertThat(starter.isRunning()).isFalse();
    }

    private static void awaitTrue(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("not true within 5 seconds");
            }
            Thread.onSpinWait();
        }
    }

    /** İlk {@code failures} başlatmada Redis'e ulaşılamıyormuş gibi davranır. */
    private static final class FlakyContainer extends RedisMessageListenerContainer {

        final AtomicInteger starts = new AtomicInteger();
        final AtomicInteger stops = new AtomicInteger();
        private final AtomicInteger failures;
        private volatile boolean listening;

        FlakyContainer(int failures) {
            this.failures = new AtomicInteger(failures);
        }

        @Override
        public void start() {
            starts.incrementAndGet();
            if (failures.getAndUpdate(left -> left > 0 ? left - 1 : 0) > 0) {
                throw new RedisConnectionFailureException("Unable to connect to Redis");
            }
            listening = true;
        }

        @Override
        public void stop() {
            stops.incrementAndGet();
            listening = false;
        }

        @Override
        public boolean isListening() {
            return listening;
        }
    }
}
