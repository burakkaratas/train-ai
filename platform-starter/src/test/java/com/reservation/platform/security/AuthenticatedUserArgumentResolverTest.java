package com.reservation.platform.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.ServletWebRequest;

/**
 * Controller parametresindeki kimlik doğrulanmış token'dan (ADR-0041): kullanıcı {@code sub} ve rollerinden, servis
 * {@code azp}'den. Token yoksa ya da eksikse bu bir yapılandırma hatasıdır (500), istemcinin hatası değil. Güvenlik
 * zinciriyle birlikte {@code RoleAuthorizationIT}.
 */
class AuthenticatedUserArgumentResolverTest {

    private static final UUID ADA = UUID.fromString("5f0c6b1e-8a7d-4c1b-9b4f-0d2a3c4e5f60");

    private final AuthenticatedUserArgumentResolver resolver = new AuthenticatedUserArgumentResolver();
    private final NativeWebRequest request = new ServletWebRequest(new MockHttpServletRequest());

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void onlyTheUserAndTheServiceAreResolvedFromTheToken() {
        assertThat(resolver.supportsParameter(parameter(0))).isTrue();
        assertThat(resolver.supportsParameter(parameter(1))).isTrue();
        assertThat(resolver.supportsParameter(parameter(2))).isFalse();
    }

    @Test
    void theUserComesFromTheSubjectAndTheRealmRoles() {
        authenticate(token().subject(ADA.toString())
                .claim("preferred_username", "ada")
                .claim("realm_access", Map.of("roles", List.of("ADMIN", "offline_access")))
                .build());

        assertThat(resolver.resolveArgument(parameter(0), null, request, null))
                .isEqualTo(new AuthenticatedUser(ADA, "ada", Set.of(Roles.ADMIN)));
    }

    /** Kullanıcı adı yoksa (ör. Keycloak'ta kapalı kapsam) kimliğin kendisi kullanıcı adıdır. */
    @Test
    void withoutAUsernameTheSubjectIsTheName() {
        authenticate(token().subject(ADA.toString()).build());

        assertThat(resolver.resolveArgument(parameter(0), null, request, null))
                .isEqualTo(new AuthenticatedUser(ADA, ADA.toString(), Set.of()));
    }

    @Test
    void theServiceComesFromTheAuthorizedParty() {
        authenticate(token().subject(UUID.randomUUID().toString())
                .claim("azp", "booking-service")
                .build());

        assertThat(resolver.resolveArgument(parameter(1), null, request, null))
                .isEqualTo(new AuthenticatedService("booking-service"));
    }

    @Test
    void aTokenWithoutTheIdentityIsUnreadable() {
        authenticate(token().claim("scope", "profile").build());

        assertUnreadable(() -> resolver.resolveArgument(parameter(0), null, request, null));
        assertUnreadable(() -> resolver.resolveArgument(parameter(1), null, request, null));
    }

    /** Güvenlik zinciri token'sız isteği buraya getirmez; gelirse 500, servis kimliği uydurmaz. */
    @Test
    void withoutAJwtThereIsNoIdentity() {
        assertUnreadable(() -> resolver.resolveArgument(parameter(0), null, request, null));

        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("ada", "parola"));
        assertUnreadable(() -> resolver.resolveArgument(parameter(0), null, request, null));
    }

    private static void assertUnreadable(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(
                        SystemException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.IDENTITY_UNREADABLE));
    }

    private static Jwt.Builder token() {
        return Jwt.withTokenValue("t").header("alg", "RS256");
    }

    private static void authenticate(Jwt jwt) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    private static MethodParameter parameter(int index) {
        Method handle = Stream.of(Controller.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("handle"))
                .findFirst()
                .orElseThrow();
        return new MethodParameter(handle, index);
    }

    /** Parametreleri çözülecek controller metodu; çağrılmaz. */
    static final class Controller {

        String handle(AuthenticatedUser user, AuthenticatedService service, String other) {
            return user + " " + service + " " + other;
        }
    }
}
