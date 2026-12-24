package com.reservation.platform.login;

import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.reservation.platform.security.ReservationLogin;
import com.reservation.platform.security.ReservationLoginSecurity;
import com.reservation.platform.security.Roles;
import com.reservation.platform.test.BrowserSession;
import com.reservation.platform.test.ReservationKeycloak;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tarayıcı girişi ve token relay (ADR-0089), gerçek Keycloak ile: kullanıcı Keycloak'ın formundan girer, uygulama kodu
 * token'la değiştirir ve token'ları oturumda tutar; uygulamanın çağırdığı API'ye (WireMock) kullanıcının kendi access
 * token'ı gider. İstemci realm dosyasındaki {@code reservation-backoffice}; geri dönüş adresi oradaki kayıtlı adres
 * ({@link BrowserSession}).
 */
@SpringBootTest(
        classes = LoginModeIT.LoginApp.class,
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "reservation.security.mode=login",
            "server.servlet.context-path=/backoffice",
            "spring.security.oauth2.client.registration.reservation-user.client-id=reservation-backoffice",
            "spring.security.oauth2.client.registration.reservation-user.client-secret=reservation-backoffice",
            "spring.security.oauth2.client.registration.reservation-user.redirect-uri="
                    + BrowserSession.REGISTERED_REDIRECT,
            "spring.http.clients.imperative.factory=jdk"
        })
class LoginModeIT {

    @RegisterExtension
    static final WireMockExtension API = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
            .build();

    @DynamicPropertySource
    static void keycloakAndApi(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("spring.http.serviceclient.api.base-url", API::baseUrl);
    }

    @LocalServerPort
    int port;

    @BeforeEach
    void api() {
        API.resetAll();
        API.stubFor(get(urlEqualTo("/whoami")).willReturn(ok("ok")));
    }

    @Test
    void anonymousIsSentToKeycloakWithPkce() {
        var browser = browser();

        assertThat(BrowserSession.location(browser.get("/relay"))).endsWith(ReservationLogin.LOGIN_PAGE);
        String authorize = BrowserSession.location(browser.get(ReservationLogin.LOGIN_PAGE));
        assertThat(authorize)
                .startsWith(ReservationKeycloak.issuerUri() + "/protocol/openid-connect/auth")
                .contains("client_id=reservation-backoffice")
                .contains("code_challenge_method=S256");
    }

    @Test
    void theUsersOwnTokenIsRelayed() {
        var browser = browser().login("ada");

        var response = browser.get("/relay");

        assertThat(response.statusCode()).isEqualTo(200);
        String authorization = API.getAllServeEvents().getFirst().getRequest().getHeader("Authorization");
        JsonNode token = payload(authorization.substring("Bearer ".length()));
        assertThat(token.path("preferred_username").asString()).isEqualTo("ada");
        assertThat(token.path("azp").asString()).isEqualTo("reservation-backoffice");
        assertThat(token.path("aud").toString()).contains("reservation-api");
        API.verify(1, getRequestedFor(urlEqualTo("/whoami")));
    }

    @Test
    void rolesComeFromTheAccessToken() {
        var browser = browser().login("orhan");

        assertThat(browser.get("/relay").statusCode()).isEqualTo(403);
        API.verify(0, getRequestedFor(urlEqualTo("/whoami")));
    }

    @Test
    void logoutEndsTheKeycloakSessionToo() {
        var browser = browser().login("ada");

        String target = BrowserSession.location(browser.post("/logout"));

        assertThat(target)
                .startsWith(ReservationKeycloak.issuerUri() + "/protocol/openid-connect/logout")
                .contains("client_id=reservation-backoffice")
                .contains("post_logout_redirect_uri=http://localhost:" + port + "/backoffice/")
                .contains("id_token_hint=");
        assertThat(BrowserSession.location(browser.get("/relay"))).endsWith(ReservationLogin.LOGIN_PAGE);
    }

    private BrowserSession browser() {
        return BrowserSession.of("http://localhost:" + port + "/backoffice", BrowserSession.REGISTERED_BACKOFFICE);
    }

    private static JsonNode payload(String jwt) {
        String json = new String(Base64.getUrlDecoder().decode(jwt.split("\\.", -1)[1]), StandardCharsets.UTF_8);
        return JsonMapper.builder().build().readTree(json);
    }

    /** API'nin bir uç noktası, kullanıcının token'ıyla. */
    @HttpExchange
    @ClientRegistrationId(ReservationLogin.REGISTRATION_ID)
    interface Api {

        @GetExchange("/whoami")
        String whoami();
    }

    /**
     * Giriş modundaki en küçük uygulama: zinciri platformun parçalarıyla kurar, her istek ADMIN ister. CSRF kapalı
     * (Sonar {@code java:S4502}): yalnızca bu test uygulamasında, çıkış POST'u belirteçsiz gitsin diye; backoffice'te
     * Vaadin CSRF'i kendisi yönetir.
     */
    @SpringBootApplication
    @ImportHttpServices(group = "api", types = Api.class)
    static class LoginApp {

        @Bean
        @SuppressWarnings("java:S4502")
        SecurityFilterChain loginChain(HttpSecurity http, ReservationLoginSecurity login) {
            login.apply(http);
            return http.authorizeHttpRequests(requests -> requests.anyRequest().hasRole(Roles.ADMIN))
                    .oauth2Login(oauth2 -> oauth2.loginPage(ReservationLogin.LOGIN_PAGE))
                    .csrf(AbstractHttpConfigurer::disable)
                    .build();
        }

        @RestController
        static class RelayController {

            private final Api api;

            RelayController(Api api) {
                this.api = api;
            }

            @GetMapping("/relay")
            String relay() {
                return api.whoami();
            }
        }
    }
}
