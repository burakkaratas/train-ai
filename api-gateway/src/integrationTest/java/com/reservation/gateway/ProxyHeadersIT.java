package com.reservation.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.gateway.RecordingBackend.Received;
import com.reservation.platform.test.ReservationKeycloak;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Gateway'in servise ilettiği proxy başlıkları (ADR-0077). Envoy'un yerine test: isteği 127.0.0.1'den (Tomcat'in iç
 * ağı, güvenilir proxy) Envoy'un başlıklarıyla yollar. Servis istemcinin gördüğü adresi ({@code X-Forwarded-Proto},
 * {@code -Host}, {@code -Port}) ve istemcinin adresini ({@code X-Forwarded-For}) tek değerle alır, RFC 7239
 * {@code Forwarded}'ı almaz. Önce gateway bu başlıkların hepsini siliyordu (trusted-proxies yoktu, CVE-2025-41235).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ProxyHeadersIT {

    static final RecordingBackend BACKEND = RecordingBackend.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("services.inventory-service.url", BACKEND::url);
    }

    @Autowired
    RestTestClient client;

    @LocalServerPort
    int port;

    @BeforeEach
    void clear() {
        BACKEND.clear();
    }

    @AfterAll
    static void stopBackend() {
        BACKEND.stop();
    }

    /**
     * Yönetici yolu (ADR-0089): {@code /api/v1/admin/inventory/**} inventory'nin {@code /api/v1/admin/**}'una; servisin
     * kendi yönetici API'si (denetim kaydı, hata mesajları) gateway'den servis adıyla ayrılır. Kullanıcının token'ı da gider.
     */
    @Test
    void theAdminPathReachesTheOwnersAdminApi() {
        String token = ReservationKeycloak.accessToken("ada");
        client.get()
                .uri("/api/v1/admin/inventory/audit-events?targetType=event&targetId=e1")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();

        Received received = BACKEND.received().getFirst();
        assertThat(received.path()).isEqualTo("/api/v1/admin/audit-events");
        assertThat(received.header("Authorization")).isEqualTo("Bearer " + token);
    }

    @Test
    void theServiceSeesTheAddressTheClientSaw() {
        client.get()
                .uri("/api/v1/events")
                .headers(headers -> {
                    headers.setBearerAuth(ReservationKeycloak.accessToken("ayse"));
                    headers.set("X-Forwarded-Proto", "https");
                    headers.set("X-Forwarded-Host", "shop.example");
                    headers.set("X-Forwarded-Port", "443");
                    headers.set("X-Forwarded-For", "203.0.113.7");
                })
                .exchange()
                .expectStatus()
                .isOk();

        Received received = BACKEND.received().getFirst();
        assertThat(received.header("X-Forwarded-Proto")).isEqualTo("https");
        assertThat(received.header("X-Forwarded-Host")).isEqualTo("shop.example");
        assertThat(received.header("X-Forwarded-Port")).isEqualTo("443");
        assertThat(received.header("X-Forwarded-For")).isEqualTo("203.0.113.7");
        assertThat(received.header("Forwarded")).isNull();
    }

    /**
     * Envoy'un isteği: {@code X-Forwarded-Proto} ve {@code X-Forwarded-For} var, {@code X-Forwarded-Host} ve
     * {@code X-Forwarded-Port} yok. Proto varken port yoksa şemanın varsayılanı sayılır (Tomcat'in RemoteIpValve'i ve
     * Spring aynı kuralda): {@code Host}'taki port düşer. Standart portta doğru; kind'da Envoy portu kendisi yazar
     * ({@code reservation-kind-gateway}'in ClientTrafficPolicy'si).
     */
    @Test
    void aForwardedProtoWithoutAPortMeansTheSchemesDefaultPort() {
        client.get()
                .uri("/api/v1/events")
                .headers(headers -> {
                    headers.setBearerAuth(ReservationKeycloak.accessToken("ayse"));
                    headers.set("X-Forwarded-Proto", "http");
                    headers.set("X-Forwarded-For", "203.0.113.7");
                })
                .exchange()
                .expectStatus()
                .isOk();

        Received received = BACKEND.received().getFirst();
        assertThat(received.header("X-Forwarded-Proto")).isEqualTo("http");
        assertThat(received.header("X-Forwarded-Host")).isEqualTo("localhost");
        assertThat(received.header("X-Forwarded-Port")).isEqualTo("80");
        assertThat(received.header("X-Forwarded-For")).isEqualTo("203.0.113.7");
    }

    /**
     * İstemci de iç ağda (kind'da Docker köprüsü, cluster içinden bir çağıran): RemoteIpValve'dan sonra isteği yapan
     * adres güvenilir, Spring Cloud Gateway gelen başlıkları silmez. Proto, host ve port eklenmez, yazılır
     * ({@code *-append: false}): servis {@code https,https} gibi iki değer görmez.
     */
    @Test
    void aClientInsideTheNetworkGetsSingleValues() {
        client.get()
                .uri("/api/v1/events")
                .headers(headers -> {
                    headers.setBearerAuth(ReservationKeycloak.accessToken("ayse"));
                    headers.set("X-Forwarded-Proto", "https");
                    headers.set("X-Forwarded-Host", "shop.example");
                    headers.set("X-Forwarded-Port", "443");
                    headers.set("X-Forwarded-For", "172.18.0.1");
                })
                .exchange()
                .expectStatus()
                .isOk();

        Received received = BACKEND.received().getFirst();
        assertThat(received.header("X-Forwarded-Proto")).isEqualTo("https");
        assertThat(received.header("X-Forwarded-Host")).isEqualTo("shop.example");
        assertThat(received.header("X-Forwarded-Port")).isEqualTo("443");
        assertThat(received.header("X-Forwarded-For")).isEqualTo("172.18.0.1");
    }

    /** kind'ın Envoy'u gibi: proto ve port birlikte, host istemcinin {@code Host}'u. */
    @Test
    void aForwardedPortKeepsTheClientsPort() {
        client.get()
                .uri("/api/v1/events")
                .headers(headers -> {
                    headers.setBearerAuth(ReservationKeycloak.accessToken("ayse"));
                    headers.set("X-Forwarded-Proto", "http");
                    headers.set("X-Forwarded-Port", String.valueOf(port));
                    headers.set("X-Forwarded-For", "203.0.113.7");
                })
                .exchange()
                .expectStatus()
                .isOk();

        Received received = BACKEND.received().getFirst();
        assertThat(received.header("X-Forwarded-Host")).isEqualTo("localhost:" + port);
        assertThat(received.header("X-Forwarded-Port")).isEqualTo(String.valueOf(port));
    }

    @Test
    void withoutAProxyTheServiceSeesTheGatewaysAddress() {
        client.get()
                .uri("/api/v1/events")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isOk();

        Received received = BACKEND.received().getFirst();
        assertThat(received.header("X-Forwarded-Proto")).isEqualTo("http");
        assertThat(received.header("X-Forwarded-Host")).isEqualTo("localhost:" + port);
        assertThat(received.header("X-Forwarded-Port")).isEqualTo(String.valueOf(port));
        assertThat(received.header("X-Forwarded-For")).isEqualTo("127.0.0.1");
    }
}
