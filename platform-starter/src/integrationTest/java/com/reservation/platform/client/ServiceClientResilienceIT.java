package com.reservation.platform.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.resilience.ReservationResilienceAutoConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.junit.jupiter.api.BeforeAll;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * Yeniden deneme ve devre kesici gerçek ağda (ADR-0069): karşı servis WireMock, hata enjeksiyonu onunla (503, kopan
 * bağlantı, okuma süresini aşan gecikme, bozuk gövde). Bağlam yalnızca HTTP istemcisi dilimi: token yok, veritabanı yok.
 * Süreler kısa: okuma 1 s, yeniden deneme 10 ms arayla, devre 4 çağrılık pencere ve 1 s açık. İstemci fabrikası JDK'ya
 * sabit: WireMock test sınıf yoluna Apache HttpClient 5 getirir, Boot onu seçerdi ve onun kendi yeniden denemesi (503 ve
 * I/O hatasında bir kez) sayımları ikiye katlardı; çalışma zamanında HC5 yok, tek yeniden deneme katmanı platformunki. Devre
 * testler arasında sıfırlanır: aynı bağlam, aynı kayıt defteri. WireMock bir istekle ısıtılır: soğuk Jetty ilk isteği
 * 300–400 ms'de alır, okuma süresi dolar ve ilk test "denenmeyen" çağrının ikinci isteğini görürdü (o ikinci istek
 * platformun yeniden denemesiydi, hata değil; ama sayılan testte sayı önemli). Okuma süresi bu yüzden 500 ms değil 1 s:
 * WireMock testle aynı JVM'de, tam {@code check} koşusunda (birçok önbellekli bağlam, GC) ısınmış Jetty de bir yanıtı
 * 500 ms'yi aşarak verdi ve bozuk gövde testi iki istek saydı (step-10).
 */
@SpringBootTest(
        classes = ServiceClientResilienceIT.Slice.class,
        webEnvironment = WebEnvironment.NONE,
        properties = {
            "spring.http.clients.imperative.factory=jdk",
            "spring.http.clients.connect-timeout=500ms",
            "spring.http.clients.read-timeout=1s",
            "reservation.client.retry.delay=10ms",
            "reservation.client.retry.max-delay=10ms",
            "reservation.client.retry.jitter=0",
            "reservation.client.circuit-breaker.sliding-window-size=4",
            "reservation.client.circuit-breaker.minimum-number-of-calls=4",
            "reservation.client.circuit-breaker.wait-duration-in-open-state=1s",
            "reservation.client.circuit-breaker.permitted-number-of-calls-in-half-open-state=1"
        })
class ServiceClientResilienceIT {

    static final String GROUP = "downstream";

    @RegisterExtension
    static final WireMockExtension DOWNSTREAM = WireMockExtension.newInstance()
            // Düz HTTP/2 kapalı: JDK HttpClient h2c'ye yükseltir, WireMock'un hata enjeksiyonu HTTP/2
            // bağlantısında çalışmaz (Jetty 12 "HTTP2ServerConnection cannot be cast"); servisler arası
            // gerçek trafik de Tomcat'e HTTP/1.1'dir.
            .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
            .build();

    @DynamicPropertySource
    static void address(DynamicPropertyRegistry registry) {
        registry.add("spring.http.serviceclient." + GROUP + ".base-url", DOWNSTREAM::baseUrl);
    }

    @Autowired
    private DownstreamClient downstream;

    @Autowired
    private ServiceClientResilience resilience;

    @BeforeAll
    static void warmUpDownstream() throws IOException, InterruptedException {
        DOWNSTREAM.stubFor(get(urlEqualTo("/warm-up")).willReturn(okJson("{}")));
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(
                    HttpRequest.newBuilder(URI.create(DOWNSTREAM.baseUrl() + "/warm-up"))
                            .build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(response.statusCode()).isEqualTo(200);
        }
    }

    @BeforeEach
    void freshCircuitAndStubs() {
        DOWNSTREAM.resetAll();
        breaker().reset();
    }

    @Test
    void a503IsRetriedAndTheSecondAnswerIsReturned() {
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/1"))
                .inScenario("flaky")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("up"));
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/1"))
                .inScenario("flaky")
                .whenScenarioStateIs("up")
                .willReturn(okJson("{\"id\":\"1\",\"name\":\"ok\"}")));

        assertThat(downstream.item("1")).isEqualTo(new Item("1", "ok"));

        DOWNSTREAM.verify(2, getRequestedFor(urlEqualTo("/items/1")));
    }

    /** Kopan bağlantı: Spring {@code ResourceAccessException}, çeviri {@code PLT-API-0001}, yeniden denenir. */
    @Test
    void aDroppedConnectionIsRetried() {
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/2"))
                .inScenario("drop")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER))
                .willSetStateTo("up"));
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/2"))
                .inScenario("drop")
                .whenScenarioStateIs("up")
                .willReturn(okJson("{\"id\":\"2\",\"name\":\"ok\"}")));

        assertThat(downstream.item("2")).isEqualTo(new Item("2", "ok"));

        DOWNSTREAM.verify(2, getRequestedFor(urlEqualTo("/items/2")));
    }

    /** Okuma süresini aşan yanıt beklenmez: 1 s'de kesilir ve yeniden denenir. */
    @Test
    void aSlowAnswerTimesOutAndIsRetried() {
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/3"))
                .inScenario("slow")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(okJson("{\"id\":\"3\",\"name\":\"late\"}").withFixedDelay(3_000))
                .willSetStateTo("up"));
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/3"))
                .inScenario("slow")
                .whenScenarioStateIs("up")
                .willReturn(okJson("{\"id\":\"3\",\"name\":\"ok\"}")));
        long start = System.nanoTime();

        assertThat(downstream.item("3")).isEqualTo(new Item("3", "ok"));

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(2_800));
        DOWNSTREAM.verify(2, getRequestedFor(urlEqualTo("/items/3")));
    }

    /** Her çağrı denenir, POST da: servisler arası uç noktalar idempotent (ADR-0042, ADR-0047). */
    @Test
    void aPostIsRetriedToo() {
        DOWNSTREAM.stubFor(post(urlEqualTo("/items"))
                .inScenario("post")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("up"));
        DOWNSTREAM.stubFor(post(urlEqualTo("/items"))
                .inScenario("post")
                .whenScenarioStateIs("up")
                .willReturn(okJson("{\"id\":\"9\",\"name\":\"new\"}")));

        assertThat(downstream.create(new Item("9", "new"))).isEqualTo(new Item("9", "new"));

        DOWNSTREAM.verify(2, postRequestedFor(urlEqualTo("/items")));
    }

    @Test
    void aClientErrorIsNotRetried() {
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/4")).willReturn(aResponse().withStatus(404)));

        assertThatThrownBy(() -> downstream.item("4"))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.remote())
                                .extracting(RemoteError::service, RemoteError::status)
                                .containsExactly(GROUP, 404));

        DOWNSTREAM.verify(1, getRequestedFor(urlEqualTo("/items/4")));
    }

    @Test
    void anUnreadableBodyIsNotRetried() {
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/5")).willReturn(okJson("{\"id\": not-json")));

        assertThatThrownBy(() -> downstream.item("5"))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_RESPONSE_INVALID));

        DOWNSTREAM.verify(1, getRequestedFor(urlEqualTo("/items/5")));
    }

    @Test
    void whenEveryAttemptFailsTheLastFailureIsThrownAfterTheBudget() {
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/6")).willReturn(aResponse().withStatus(503)));

        assertThatThrownBy(() -> downstream.item("6"))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.remote())
                                .extracting(RemoteError::status)
                                .isEqualTo(503));

        DOWNSTREAM.verify(3, getRequestedFor(urlEqualTo("/items/6")));
    }

    /** Devre: ardışık düşüşler açar; açıkken çağrı ağa çıkmadan 503 {@code PLT-API-0004} ve {@code Retry-After}. */
    @Test
    void consecutiveFailuresOpenTheCircuitAndCallsAreRejectedWithoutANetworkCall() {
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/7")).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));

        // İki çağrı × üç deneme = altı düşüş; pencere dört, eşik %50.
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> downstream.item("7")).isInstanceOf(ApiCallException.class);
        }
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int reached = reached("/items/7");

        assertThatThrownBy(() -> downstream.item("7")).isInstanceOfSatisfying(ApiCallException.class, failed -> {
            assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE);
            assertThat(failed.retryAfter()).isEqualTo(Duration.ofSeconds(1));
        });
        DOWNSTREAM.verify(reached, getRequestedFor(urlEqualTo("/items/7")));
    }

    /**
     * Bekleme bitince yarı açık: tek deneme çağrısı ağa çıkar. Düşerse devre yeniden açılır ve aynı çağrının yeniden
     * denemesi ağa çıkmadan reddedilir ({@code PLT-API-0004}: yeniden deneme devreyi sarar, açık devre kalıcı sayılır ve
     * denenmez); başarılıysa devre kapanır. Düşüş 503 ile: kopan bağlantıda JDK istemcisi boşta kalmış bağlantıyı bir kez
     * kendisi yeniler, istek sayısı o zaman net olmazdı.
     */
    @Test
    void afterTheWaitAProbeCallClosesOrReopensTheCircuit() throws InterruptedException {
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/8")).willReturn(aResponse().withStatus(503)));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> downstream.item("8")).isInstanceOf(ApiCallException.class);
        }
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);
        int reached = reached("/items/8");

        Thread.sleep(1_100);
        assertThatThrownBy(() -> downstream.item("8"))
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.DOWNSTREAM_UNAVAILABLE));
        assertThat(breaker().getState()).as("düşen deneme devreyi yeniden açar").isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(reached("/items/8")).as("yalnızca deneme çağrısı ağa çıktı").isEqualTo(reached + 1);

        Thread.sleep(1_100);
        DOWNSTREAM.resetAll();
        DOWNSTREAM.stubFor(get(urlEqualTo("/items/8")).willReturn(okJson("{\"id\":\"8\",\"name\":\"back\"}")));
        assertThat(downstream.item("8")).isEqualTo(new Item("8", "back"));
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        DOWNSTREAM.verify(1, getRequestedFor(urlEqualTo("/items/8")));
    }

    private int reached(String url) {
        return DOWNSTREAM
                .countRequestsMatching(getRequestedFor(urlEqualTo(url)).build())
                .getCount();
    }

    private CircuitBreaker breaker() {
        return resilience.circuitBreakers().circuitBreaker(GROUP);
    }

    record Item(String id, String name) {}

    @HttpExchange("/items")
    interface DownstreamClient {

        @GetExchange("/{id}")
        Item item(@PathVariable String id);

        @PostExchange
        Item create(@RequestBody Item body);
    }

    /** HTTP istemcisi dilimi (sözleşme testinin dilimiyle aynı, ADR-0048) ve test grubu. */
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
    @ImportHttpServices(group = GROUP, types = DownstreamClient.class)
    static class Slice {}
}
