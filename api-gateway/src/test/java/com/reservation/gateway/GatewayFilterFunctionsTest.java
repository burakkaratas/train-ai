package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.servlet.function.ServerRequest;

/** İstek sınırının anahtarındaki çağıran (ADR-0077): token'ın {@code sub}'ı, yoksa {@code azp}'si, yoksa adres. */
class GatewayFilterFunctionsTest {

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void aTokenWithASubjectIsTheUser() {
        authenticate(Map.of("sub", "f3a1", "azp", "web"));

        assertThat(GatewayFilterFunctions.caller(request())).isEqualTo("user:f3a1");
    }

    @Test
    void aTokenWithoutASubjectIsItsClient() {
        authenticate(Map.of("azp", "booking-service"));

        assertThat(GatewayFilterFunctions.caller(request())).isEqualTo("client:booking-service");
    }

    @Test
    void aTokenWithNeitherIsTheAddress() {
        authenticate(Map.of("iss", "http://keycloak"));

        assertThat(GatewayFilterFunctions.caller(request())).isEqualTo("ip:203.0.113.7");
    }

    @Test
    void anAnonymousRequestIsTheAddress() {
        SecurityContextHolder.getContext()
                .setAuthentication(new AnonymousAuthenticationToken(
                        "key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        assertThat(GatewayFilterFunctions.caller(request())).isEqualTo("ip:203.0.113.7");
    }

    @Test
    void noAuthenticationIsTheAddress() {
        assertThat(GatewayFilterFunctions.caller(request())).isEqualTo("ip:203.0.113.7");
    }

    private static void authenticate(Map<String, Object> claims) {
        Jwt jwt = new Jwt("token", Instant.EPOCH, Instant.EPOCH.plusSeconds(60), Map.of("alg", "RS256"), claims);
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    private static ServerRequest request() {
        MockHttpServletRequest servlet = new MockHttpServletRequest("GET", "/api/v1/events");
        servlet.setRemoteAddr("203.0.113.7");
        List<HttpMessageConverter<?>> converters = List.of();
        return ServerRequest.create(servlet, converters);
    }
}
