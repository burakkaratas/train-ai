package com.reservation.platform.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.concurrent.StructuredTaskScope;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class UserLogContextFilterTest {

    private static final String SUBJECT = "0198914f-31ff-4bba-a0bd-7571f401c816";

    private final UserLogContextFilter filter = new UserLogContextFilter();

    private final AtomicReference<@Nullable String> seenByTheChain = new AtomicReference<>();

    private final AtomicReference<@Nullable Object> attribute = new AtomicReference<>();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    @Test
    void userIdIsTheTokenSubjectWhileTheRequestRuns() throws Exception {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(SUBJECT)
                .claim("preferred_username", "orhan")
                .claim("email", "orhan@example.com")
                .issuedAt(Instant.now())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));

        run();

        assertThat(seenByTheChain.get()).isEqualTo(SUBJECT);
        // Erişim satırı istek bitince okur: aynı değer isteğin özniteliğinde de durur (ADR-0060).
        assertThat(attribute.get()).isEqualTo(SUBJECT);
        // İstek bitti: aynı thread'in sonraki işi eski kullanıcıyı taşımaz.
        assertThat(MDC.get(UserLogContextFilter.USER_ID)).isNull();
    }

    /**
     * Scoped Value (JEP 506, ADR-0065): kullanıcı isteğin kapsamında bağlıdır ve isteğin içinde açılan bir Structured
     * Concurrency kapsamının alt görevine miras kalır; MDC ({@code ThreadLocal}) kalmaz. İstek bitince bağ çözülür.
     */
    @Test
    void theUserIsInTheRequestScopeAndInheritedByItsSubtasks() throws Exception {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(SUBJECT)
                .issuedAt(Instant.now())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        var inTheChain = new AtomicReference<@Nullable String>();
        var inTheSubtask = new AtomicReference<@Nullable String>();
        var mdcInTheSubtask = new AtomicReference<@Nullable String>();

        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (request, response) -> {
            inTheChain.set(RequestScope.userId());
            try (var scope = StructuredTaskScope.open()) {
                scope.fork(() -> {
                    inTheSubtask.set(RequestScope.userId());
                    mdcInTheSubtask.set(MDC.get(UserLogContextFilter.USER_ID));
                });
                scope.join();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });

        assertThat(inTheChain.get()).isEqualTo(SUBJECT);
        assertThat(inTheSubtask.get()).isEqualTo(SUBJECT);
        assertThat(mdcInTheSubtask.get()).isNull();
        assertThat(RequestScope.hasUser()).isFalse();
        assertThat(RequestScope.userId()).isNull();
    }

    @Test
    void anonymousRequestHasNoUserId() throws Exception {
        run();

        assertThat(seenByTheChain.get()).isNull();
        assertThat(attribute.get()).isNull();
    }

    @Test
    void onlyTokensAreLogged() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("orhan", "secret"));

        run();

        assertThat(seenByTheChain.get()).isNull();
    }

    private void run() throws Exception {
        filter.doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), (request, response) -> {
            seenByTheChain.set(MDC.get(UserLogContextFilter.USER_ID));
            attribute.set(request.getAttribute(ReservationRequestAttributes.USER_ID));
        });
    }
}
