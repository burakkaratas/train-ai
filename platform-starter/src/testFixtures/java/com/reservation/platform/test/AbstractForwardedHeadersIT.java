package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ForwardedHeadersTestConfiguration.Seen;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Proxy başlıkları (ADR-0077). Her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class ForwardedHeadersIT extends AbstractForwardedHeadersIT {}
 * }</pre>
 *
 * <p>Servis güvenilir bir proxy'nin arkasında (gateway, Envoy; Tomcat'in iç ağları, testte 127.0.0.1):
 * {@code X-Forwarded-*} isteğin adresine uygulanır. {@code Location} gibi mutlak adresler istemcinin gördüğü adresle
 * kurulur, istek yapanın adresi istemcininki olur (platformun {@code server.request.header.forwarded.strategy=web-server}
 * varsayılanı). Önce servis kendi adresini yazıyordu (step-01.14): istemci kümenin iç adresine yönleniyordu.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(ForwardedHeadersTestConfiguration.class)
public abstract class AbstractForwardedHeadersIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    private RestTestClient client;

    @LocalServerPort
    private int port;

    @Test
    void theAddressTheClientSawIsUsed() {
        Seen seen = client.get()
                .uri(ForwardedHeadersTestConfiguration.PATH)
                .headers(headers -> {
                    headers.setBearerAuth(ReservationKeycloak.accessToken("ayse"));
                    headers.set("X-Forwarded-Proto", "https");
                    headers.set("X-Forwarded-Host", "shop.example");
                    headers.set("X-Forwarded-Port", "443");
                    headers.set("X-Forwarded-For", "203.0.113.7");
                })
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Seen.class)
                .returnResult()
                .getResponseBody();

        assertThat(seen)
                .isEqualTo(new Seen("https://shop.example" + ForwardedHeadersTestConfiguration.PATH, "203.0.113.7"));
    }

    @Test
    void withoutAProxyTheRequestIsAsItCame() {
        Seen seen = client.get()
                .uri(ForwardedHeadersTestConfiguration.PATH)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Seen.class)
                .returnResult()
                .getResponseBody();

        assertThat(seen)
                .isEqualTo(new Seen("http://localhost:" + port + ForwardedHeadersTestConfiguration.PATH, "127.0.0.1"));
    }
}
