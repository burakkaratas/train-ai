package com.reservation.backoffice.adapter.out.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.reservation.backoffice.application.AuditEntry;
import com.reservation.backoffice.application.EventDetail;
import com.reservation.backoffice.application.Reconciliation;
import com.reservation.backoffice.application.Revenue;
import com.reservation.platform.client.ReservationServiceClientAutoConfiguration;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import com.reservation.platform.security.ReservationLogin;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.HttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.imperative.ImperativeHttpClientAutoConfiguration;
import org.springframework.boot.http.client.autoconfigure.service.HttpServiceClientPropertiesAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.service.HttpServiceClientAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Gateway adaptörü gerçek HTTP'de (ADR-0089): gateway'in yerinde WireMock. Yollar, sorgu parametreleri, sürüm başlığı
 * (If-Match), yanıtın eşlenmesi ve servisin reddinin {@code ApiCallException}'a çevrilmesi. Kullanıcının token'ı burada
 * sabit bir yöneticiden gelir; oturumdaki token'ın taşınması platformun testinde (LoginModeIT), gerçek Keycloak'la.
 */
@SpringBootTest(
        classes = GatewayAdapterIT.Slice.class,
        webEnvironment = WebEnvironment.NONE,
        properties = {"spring.http.clients.imperative.factory=jdk", "reservation.client.retry.delay=10ms"})
class GatewayAdapterIT {

    private static final UUID EVENT = UUID.fromString("5a1d0f3e-3c1b-4d7e-9f2a-0b1c2d3e4f50");
    private static final UUID PROVIDER = UUID.fromString("0b9e0a3c-7a51-4a8b-9a77-1f2e3d4c5b6a");

    @RegisterExtension
    static final WireMockExtension GATEWAY = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
            .build();

    @DynamicPropertySource
    static void gateway(DynamicPropertyRegistry registry) {
        registry.add("spring.http.serviceclient.gateway.base-url", GATEWAY::baseUrl);
    }

    @Autowired
    GatewayAdapter adapter;

    @BeforeEach
    void reset() {
        GATEWAY.resetAll();
    }

    @Test
    void revenueCarriesTheUsersTokenAndTheRange() {
        GATEWAY.stubFor(get(urlEqualTo("/api/v1/reports/revenue?from=2026-12-01&to=2026-12-08"))
                .willReturn(okJson("""
                        {"days":[{"day":"2026-12-03","currency":"TRY","net":150.00,"captured":2,"refunded":1}],
                         "asOf":"2026-12-24T09:12:03Z","ignored":true}""")));

        Revenue revenue = adapter.revenue(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-08"));

        assertThat(revenue)
                .isEqualTo(new Revenue(
                        java.util.List.of(
                                new Revenue.Day(LocalDate.parse("2026-12-03"), "TRY", new BigDecimal("150.00"), 2, 1)),
                        Instant.parse("2026-12-24T09:12:03Z")));
        GATEWAY.verify(getRequestedFor(urlEqualTo("/api/v1/reports/revenue?from=2026-12-01&to=2026-12-08"))
                .withHeader("Authorization", equalTo("Bearer user-token")));
    }

    @Test
    void reconciliationIsAPostForTheDay() {
        GATEWAY.stubFor(post(urlEqualTo("/api/v1/reports/reconciliations?day=2026-12-23"))
                .willReturn(okJson("""
                        {"day":"2026-12-23","sources":[{"source":"booking","matches":false,"differences":[
                          {"status":"CONFIRMED","currency":"TRY","ownerCount":42,"readModelCount":41,
                           "ownerAmount":31500.00,"readModelAmount":30750.00}]}]}""")));

        Reconciliation result = adapter.reconcile(LocalDate.parse("2026-12-23"));

        assertThat(result.sources()).singleElement().satisfies(source -> {
            assertThat(source.matches()).isFalse();
            assertThat(source.differences())
                    .containsExactly(new Reconciliation.Difference(
                            "CONFIRMED", "TRY", 42, 41, new BigDecimal("31500.00"), new BigDecimal("30750.00")));
        });
    }

    @Test
    void commandsSendTheShownVersionAsIfMatch() {
        GATEWAY.stubFor(get(urlEqualTo("/api/v1/events/" + EVENT)).willReturn(okJson(event("DRAFT", 3))));
        GATEWAY.stubFor(post(urlEqualTo("/api/v1/events/" + EVENT + "/publish"))
                .withHeader("If-Match", equalTo("\"3\""))
                .willReturn(okJson(event("PUBLISHED", 4))));
        GATEWAY.stubFor(post(urlEqualTo("/api/v1/events/" + EVENT + "/cancel"))
                .withHeader("If-Match", equalTo("\"4\""))
                .willReturn(okJson(event("CANCELLED", 5))));

        assertThat(adapter.find(EVENT)).isEqualTo(detail("DRAFT", 3));
        assertThat(adapter.publish(EVENT, 3)).isEqualTo(detail("PUBLISHED", 4));
        assertThat(adapter.cancel(EVENT, 4)).isEqualTo(detail("CANCELLED", 5));
        GATEWAY.verify(1, postRequestedFor(urlEqualTo("/api/v1/events/" + EVENT + "/publish")));
    }

    /** Sahibin yönetici API'si gateway'de servisin adıyla; önce ve sonra JSON metni olarak. */
    @Test
    void theTimelineComesFromTheOwnersAdminApi() {
        GATEWAY.stubFor(get(urlEqualTo("/api/v1/admin/inventory/audit-events?targetType=event&targetId=" + EVENT))
                .willReturn(okJson("""
                        [{"id":7,"occurredAt":"2026-12-24T09:15:00Z","actorId":"%s","actorName":"ada",
                          "actorRoles":["ADMIN"],"action":"event.publish","targetType":"event","targetId":"%s",
                          "outcome":"success","errorCode":null,"before":{"status":"DRAFT"},
                          "after":{"status":"PUBLISHED"},"traceId":null},
                         {"id":6,"occurredAt":"2026-12-24T09:14:00Z","actorId":"%s","actorName":"zeynep",
                          "actorRoles":["PROVIDER"],"action":"event.cancel","targetType":"event","targetId":"%s",
                          "outcome":"failure","errorCode":"INV-BUS-0004","before":null,"after":null,"traceId":null}]""".formatted(PROVIDER, EVENT, PROVIDER, EVENT))));

        assertThat(adapter.ofEvent(EVENT))
                .containsExactly(
                        new AuditEntry(
                                Instant.parse("2026-12-24T09:15:00Z"),
                                "ada",
                                "event.publish",
                                "success",
                                null,
                                "{\"status\":\"DRAFT\"}",
                                "{\"status\":\"PUBLISHED\"}"),
                        new AuditEntry(
                                Instant.parse("2026-12-24T09:14:00Z"),
                                "zeynep",
                                "event.cancel",
                                "failure",
                                "INV-BUS-0004",
                                null,
                                null));
    }

    /** Servisin reddi (sürüm değişmiş) servisin koduyla çıkar; ekran onu gösterir, yeniden denenmez. */
    @Test
    void aRejectionKeepsTheServicesCode() {
        GATEWAY.stubFor(post(urlEqualTo("/api/v1/events/" + EVENT + "/publish"))
                .willReturn(aResponse()
                        .withStatus(409)
                        .withHeader("Content-Type", "application/problem+json")
                        .withBody("{\"errorCode\":\"PLT-BUS-0003\",\"detail\":\"Kayıt bu arada değişti\"}")));

        assertThatThrownBy(() -> adapter.publish(EVENT, 3))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failure -> assertThat(failure.remote())
                                .isEqualTo(new RemoteError("gateway", 409, "PLT-BUS-0003", "Kayıt bu arada değişti")));
        GATEWAY.verify(1, postRequestedFor(urlEqualTo("/api/v1/events/" + EVENT + "/publish")));
    }

    private static String event(String status, long version) {
        return String.format(Locale.ROOT, """
                {"id":"%s","providerId":"%s","name":"Konser","resourceId":"%s","startsAt":"2027-01-10T18:00:00Z",
                 "endsAt":"2027-01-10T21:00:00Z","prices":[],"status":"%s","version":%d}""", EVENT, PROVIDER, UUID.randomUUID(), status, version);
    }

    private static EventDetail detail(String status, long version) {
        return new EventDetail(
                EVENT,
                PROVIDER,
                "Konser",
                Instant.parse("2027-01-10T18:00:00Z"),
                Instant.parse("2027-01-10T21:00:00Z"),
                status,
                version);
    }

    /** HTTP istemcisi dilimi (platformun ServiceClientResilienceIT'iyle aynı) ve oturumun yerine sabit bir token. */
    @SpringBootConfiguration(proxyBeanMethods = false)
    @ImportAutoConfiguration({
        JacksonAutoConfiguration.class,
        HttpMessageConvertersAutoConfiguration.class,
        HttpClientAutoConfiguration.class,
        ImperativeHttpClientAutoConfiguration.class,
        RestClientAutoConfiguration.class,
        HttpServiceClientPropertiesAutoConfiguration.class,
        HttpServiceClientAutoConfiguration.class,
        ReservationResilienceAutoConfiguration.class,
        ReservationServiceClientAutoConfiguration.class
    })
    @Import(GatewayAdapter.class)
    static class Slice {

        @Bean
        OAuth2AuthorizedClientManager userToken() {
            var registration = ClientRegistration.withRegistrationId(ReservationLogin.REGISTRATION_ID)
                    .clientId("reservation-backoffice")
                    .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                    .tokenUri("http://keycloak.invalid/token")
                    .build();
            var token = new OAuth2AccessToken(
                    OAuth2AccessToken.TokenType.BEARER,
                    "user-token",
                    Instant.now(),
                    Instant.now().plusSeconds(300));
            return _ -> new OAuth2AuthorizedClient(registration, "ada", token);
        }
    }
}
