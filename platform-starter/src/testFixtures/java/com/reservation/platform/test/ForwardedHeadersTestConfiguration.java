package com.reservation.platform.test;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * {@link AbstractForwardedHeadersIT}'in uç noktası: servislerin {@code Location}'ı kurduğu yolla
 * ({@link ServletUriComponentsBuilder#fromCurrentRequest()}) isteğin adresini ve istek yapanın adresini döner.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(ForwardedHeadersTestConfiguration.ForwardedHeadersTestController.class)
public class ForwardedHeadersTestConfiguration {

    static final String PATH = "/api/v1/test-forwarded-headers";

    /** İsteğin servisin gözünden adresi ve istek yapan. */
    public record Seen(String location, String remoteAddress) {}

    @RestController
    static class ForwardedHeadersTestController {

        @GetMapping(PATH)
        Seen seen(HttpServletRequest request) {
            return new Seen(
                    ServletUriComponentsBuilder.fromCurrentRequest().build().toUriString(), request.getRemoteAddr());
        }
    }
}
