package com.reservation.platform.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

class ClickHouseReadsTest {

    private final ClickHouseReads reads =
            new ClickHouseReads(ReservationCircuitBreakers.noop(), CircuitBreakerSettings.defaults());

    static Stream<RuntimeException> unavailable() {
        return Stream.of(
                new CannotGetJdbcConnectionException("pool", new SQLTransientConnectionException("timeout")),
                new DataAccessResourceFailureException("read", new SQLException("io", new SocketTimeoutException())),
                new UncheckedIOException(new ConnectException("refused")),
                new DataAccessResourceFailureException("closed", new SQLRecoverableException("closed")),
                new QueryTimeoutException("slow"));
    }

    @ParameterizedTest
    @MethodSource("unavailable")
    void unreachableIsAFailureAndAnswersPlt0001(RuntimeException failure) {
        assertThat(ClickHouseReads.isUnavailable(failure)).isTrue();
        assertThatThrownBy(() -> reads.read(() -> {
                    throw failure;
                }))
                .isInstanceOfSatisfying(ApiCallException.class, error -> {
                    assertThat(error.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE);
                    assertThat(error.retryAfter()).isNull();
                })
                .hasCause(failure);
    }

    /** Sorgunun kendi hatası: sunucu yanıt verdi. Olduğu gibi döner, devreyi açmaz. */
    @Test
    void aQueryErrorIsPassedOnAndKeepsTheCircuitClosed() {
        RuntimeException grammar = new BadSqlGrammarException("read", "SELECT", new SQLException("UNKNOWN_SETTING"));
        assertThat(ClickHouseReads.isUnavailable(grammar)).isFalse();
        for (int call = 0; call < 10; call++) {
            assertThatThrownBy(() -> reads.read(() -> {
                        throw grammar;
                    }))
                    .isSameAs(grammar);
        }
        assertThat(reads.circuit().state()).isEqualTo("closed");
    }

    /** Yanıt, ne olursa olsun, başarıdır: on yanıt devreyi açmaz. */
    @Test
    void anAnswerIsReturnedAndKeepsTheCircuitClosed() {
        for (int call = 0; call < 10; call++) {
            assertThat(reads.read(() -> 42)).isEqualTo(42);
        }
        assertThat(reads.circuit().state()).isEqualTo("closed");
    }

    /** Beş düşüşün beşi: devre açılır, sorgu denenmez, 503 ve devrenin bekleme süresi. */
    @Test
    void anOpenCircuitDoesNotQuery() {
        for (int call = 0; call < 5; call++) {
            assertThatThrownBy(() -> reads.read(() -> {
                        throw new QueryTimeoutException("slow");
                    }))
                    .isInstanceOf(ApiCallException.class);
        }
        assertThatThrownBy(() -> reads.read(() -> {
                    throw new AssertionError("denenmemeli");
                }))
                .isInstanceOfSatisfying(ApiCallException.class, open -> {
                    assertThat(open.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE);
                    assertThat(open.retryAfter()).isEqualTo(Duration.ofSeconds(10));
                });
        assertThat(reads.circuit().state()).isEqualTo("open");
    }
}
