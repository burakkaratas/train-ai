package com.reservation.platform.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisException;
import io.opentelemetry.api.OpenTelemetry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;

/**
 * Devre kesicili şablonun kararları (ADR-0070), ağsız: bağlantı fabrikası sahte, hatayı callback fırlatır (Lettuce'un
 * adapter'ı da hatayı {@code DataAccessException} olarak callback'in içinde fırlatır). Pencere 4, en az 2 çağrı, %50.
 */
class ResilientStringRedisTemplateTest {

    private static final CircuitBreakerSettings SMALL = new CircuitBreakerSettings(4, 2, 50, Duration.ofMinutes(1), 1);

    private final RedisConnectionFactory connections = mock(RedisConnectionFactory.class);
    private final AtomicInteger calls = new AtomicInteger();
    private ResilientStringRedisTemplate redis;

    @BeforeEach
    void template() {
        when(connections.getConnection()).thenReturn(mock(RedisConnection.class));
        redis = new ResilientStringRedisTemplate(
                connections, new ReservationCircuitBreakers(OpenTelemetry.noop()), SMALL);
        redis.afterPropertiesSet();
    }

    @Test
    void unreachableRedisOpensTheCircuitAndTheNextCommandIsRejectedWithoutReachingRedis() {
        failTwice(new RedisConnectionFailureException("Redis connection failed"));

        assertThat(redis.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThatThrownBy(() -> redis.execute(counting("ok")))
                .isInstanceOf(RedisCircuitOpenException.class)
                .isInstanceOf(RedisConnectionFailureException.class)
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("60000 ms");
        assertThat(calls).as("devre açıkken callback çalışmaz").hasValue(0);
        verify(connections, times(2)).getConnection();
    }

    @Test
    void commandTimeoutCountsAsRedisBeingDown() {
        failTwice(new QueryTimeoutException("Redis command timed out"));

        assertThat(redis.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    /** Bağlantı kopukken Lettuce komutu tamponlamaz, reddeder (ADR-0073): bu da Redis'in yokluğudur. */
    @Test
    void aCommandRejectedWhileDisconnectedCountsAsRedisBeingDown() {
        failTwice(new RedisSystemException(
                "Redis exception", new RedisException("Currently not connected. Commands are rejected.")));

        assertThat(redis.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    /** Sunucunun döndürdüğü hata ({@code RedisCommandExecutionException}) Redis'in yanıtıdır, devreyi açmaz. */
    @Test
    void aServerErrorWrappedBySpringKeepsTheCircuitClosed() {
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> redis.execute(failing(new RedisSystemException(
                            "Error in execution", new RedisCommandExecutionException("ERR unknown command")))))
                    .isInstanceOf(RedisSystemException.class);
        }

        assertThat(redis.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void aFailingCommandIsRedisAnsweringAndKeepsTheCircuitClosed() {
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> redis.execute(failing(new RedisSystemException("WRONGTYPE", null))))
                    .isInstanceOf(RedisSystemException.class);
        }

        assertThat(redis.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(redis.execute(counting("ok"))).isEqualTo("ok");
    }

    @Test
    void halfOpenTrialThatSucceedsClosesTheCircuit() {
        failTwice(new RedisConnectionFailureException("down"));
        redis.circuitBreaker().transitionToHalfOpenState();

        assertThat(redis.execute(counting("back"))).isEqualTo("back");

        assertThat(redis.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void halfOpenTrialThatFailsReopensTheCircuit() {
        failTwice(new RedisConnectionFailureException("down"));
        redis.circuitBreaker().transitionToHalfOpenState();

        assertThatThrownBy(() -> redis.execute(failing(new QueryTimeoutException("still down"))))
                .isInstanceOf(QueryTimeoutException.class);

        assertThat(redis.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThatThrownBy(() -> redis.execute(counting("x"))).isInstanceOf(RedisCircuitOpenException.class);
    }

    @Test
    void successfulCommandsPassThrough() {
        assertThat(redis.execute(counting("value"))).isEqualTo("value");
        assertThat(redis.circuitBreaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        verify(connections, times(1)).getConnection();
    }

    private void failTwice(DataAccessException failure) {
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> redis.execute(failing(failure))).isSameAs(failure);
        }
    }

    private RedisCallback<String> counting(String result) {
        return connection -> {
            calls.incrementAndGet();
            return result;
        };
    }

    private static RedisCallback<String> failing(DataAccessException failure) {
        return connection -> {
            throw failure;
        };
    }
}
