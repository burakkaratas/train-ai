package com.reservation.backoffice;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.security.ReservationLogin;
import com.reservation.platform.test.BrowserSession;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Yalnızca ADMIN (ADR-0089), gerçek Keycloak ve gerçek giriş formuyla: ada (ADMIN) arayüzü açar; orhan (PROVIDER) ve
 * ayse (CUSTOMER) girişi yapar ama 403 alır, arayüzün ilk sayfası bile gelmez. Girişsiz istek Keycloak'a yönlenir.
 * Rollerin ikisi de hiyerarşide ADMIN'in altında: "giriş yaptı" yetmez.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.security.oauth2.client.registration.reservation-user.client-secret=reservation-backoffice",
            "spring.security.oauth2.client.registration.reservation-user.redirect-uri="
                    + BrowserSession.REGISTERED_REDIRECT
        })
class AdminOnlyIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @LocalServerPort
    int port;

    @Test
    void anonymousIsSentToKeycloak() {
        var response = browser().get("/");

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(BrowserSession.location(response)).endsWith(ReservationLogin.LOGIN_PAGE);
    }

    @Test
    void theAdminOpensTheBackoffice() {
        var response = browser().login("ada").get("/");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).containsIgnoringCase("<!doctype html>");
    }

    /**
     * Sayfanın JavaScript'i Vaadin'in hazır üretim paketinden, jar'ın içinden gelir (ADR-0089): build Node çalıştırmaz, paket
     * yalnızca kullanılan bileşenlerle de yetmeli. Sayfanın yüklediği modül yöneticiye 200 döner.
     */
    @Test
    void theAdminGetsTheUisBundleFromTheJar() {
        var browser = browser().login("ada");
        Matcher module = Pattern.compile("src=\"(?:\\./)?(VAADIN/build/[^\"]+\\.js)\"")
                .matcher(browser.get("/").body());

        assertThat(module.find()).as("sayfa Vaadin'in paketini yüklüyor").isTrue();
        var bundle = browser.get("/" + module.group(1));
        assertThat(bundle.statusCode()).isEqualTo(200);
        assertThat(bundle.headers().firstValue("Content-Type"))
                .hasValueSatisfying(type -> assertThat(type).contains("javascript"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"orhan", "ayse"})
    void everyoneElseIsForbiddenAfterLogin(String username) {
        assertThat(browser().login(username).get("/").statusCode()).isEqualTo(403);
    }

    private BrowserSession browser() {
        return BrowserSession.of("http://localhost:" + port + "/backoffice", BrowserSession.REGISTERED_BACKOFFICE);
    }
}
