package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import java.net.ConnectException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Devreye ne sayılır (ADR-0077): ulaşılamayan servis ve 5xx yanıt. Başka bir hata, 4xx ve yanıt olmayan bir sonuç
 * devreyi açmaz. Akışın kendisi {@code ProxyCircuitBreakerIT}'te.
 */
class ProxyCircuitBreakersTest {

    @Test
    void onlyAnUnreachableServiceIsAFailure() {
        assertThat(ProxyCircuitBreakers.isUnreachable(new ApiCallException(
                        PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, new ConnectException("refused"))))
                .isTrue();
        assertThat(ProxyCircuitBreakers.isUnreachable(new ApiCallException(
                        PlatformErrorCodes.DOWNSTREAM_RESPONSE_INVALID, new IllegalStateException("body"))))
                .isFalse();
        assertThat(ProxyCircuitBreakers.isUnreachable(new IllegalStateException("bug")))
                .isFalse();
    }

    @Test
    void onlyAServerErrorResponseIsAFailedResult() {
        assertThat(ProxyCircuitBreakers.isServerError(
                        ServerResponse.status(HttpStatus.BAD_GATEWAY).build()))
                .isTrue();
        assertThat(ProxyCircuitBreakers.isServerError(
                        ServerResponse.status(HttpStatus.NOT_FOUND).build()))
                .isFalse();
        assertThat(ProxyCircuitBreakers.isServerError("not a response")).isFalse();
    }
}
