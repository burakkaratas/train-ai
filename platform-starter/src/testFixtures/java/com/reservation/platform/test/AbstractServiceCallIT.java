package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.client.ServiceClientResilience;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.test.ServiceCallTestConfiguration.Caller;
import com.reservation.platform.test.ServiceCallTestConfiguration.SelfClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Servisler arası çağrı (ADR-0041). Her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class ServiceCallIT extends AbstractServiceCallIT {}
 * }</pre>
 *
 * <p>Servis kendi kendini bir HTTP Interface ile çağırır ({@link ServiceCallTestConfiguration}). Böylece her servisin
 * Keycloak'taki istemcisi (adı {@code spring.application.name}) ve platformun ayarları gerçekten sınanır: token
 * alınır, saklanır, servis rolü kullanıcı rollerinden ayrı, karşı tarafın hata kodu korunur, yavaş servis beklenmez.
 *
 * <p>Port sabit ve önceden seçilir: istemcinin adresi uygulama açılırken bilinmeli ({@code local.server.port} ise
 * sunucu açıldıktan sonra yazılır).
 */
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@AutoConfigureRestTestClient
@Import(ServiceCallTestConfiguration.class)
public abstract class AbstractServiceCallIT {

    /** Yavaş uç noktanın süresi; platformun okuma zaman aşımından (2 saniye) ve grubunkinden (1 saniye) uzun. */
    static final long SLOW_MILLIS = 3_000;

    /**
     * Test grubunun kendi okuma süresi ({@code spring.http.serviceclient.<grup>.read-timeout}); platformun genel 2
     * saniyesinden kısa. Bütçe bununla hesaplanır: genel ayar geçseydi üç deneme bütçeyi aşardı (ADR-0041, ADR-0077).
     */
    static final Duration GROUP_READ_TIMEOUT = Duration.ofSeconds(1);

    /** İlk deneme + iki yeniden deneme (ADR-0069, platform varsayılanı). */
    static final int ATTEMPTS = 3;

    /**
     * Yeniden deneme bütçesi: her deneme grubun okuma süresinde (1 s) kesilir, aralarda 0,1 ve 0,2 s; pay 0,7 s. Genel
     * ayarın 2 saniyesiyle üç deneme en az 6 s sürerdi.
     */
    static final Duration RETRY_BUDGET =
            GROUP_READ_TIMEOUT.multipliedBy(ATTEMPTS).plusMillis(300 + 700);

    private static final int PORT = freePort();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("server.port", () -> PORT);
        registry.add(
                "spring.http.serviceclient." + ServiceCallTestConfiguration.GROUP + ".base-url",
                () -> "http://localhost:" + PORT);
        registry.add(
                "spring.http.serviceclient." + ServiceCallTestConfiguration.GROUP + ".read-timeout",
                GROUP_READ_TIMEOUT::toString);
    }

    @Autowired
    private SelfClient self;

    @Autowired
    private RestTestClient client;

    @Value("${spring.application.name}")
    private String application;

    @Autowired
    private ServiceClientResilience resilience;

    /**
     * Devre kesici testler arasında sıfırlanır (ADR-0069): yavaş ve takılan uç nokta testleri üçer düşüş biriktirir, pencere
     * dolunca devre açılır ve sonraki testler karşı servise değil {@code PLT-API-0004}'e çarpardı.
     */
    @BeforeEach
    void freshCircuits() {
        resilience.circuitBreakers().getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    /** Servis kendi istemcisinin token'ıyla gelir; çağrılan taraf onu istemcinin adıyla tanır. */
    @Test
    void aServiceCallsWithItsOwnToken() {
        assertThat(self.caller().clientId()).isEqualTo(application);
    }

    /** Token her çağrıda alınmaz: süresi dolana kadar aynı token. */
    @Test
    void theTokenIsReused() {
        assertThat(self.caller().tokenId()).isEqualTo(self.caller().tokenId());
    }

    /** Başka bir servisin token'ı da kabul edilir; çağıran kendi adıyla görünür. */
    @Test
    void anotherServiceIsNamedByItsClientId() {
        Caller caller = client.get()
                .uri(ServiceCallTestConfiguration.PATH + "/caller")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.serviceToken("booking-service")))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Caller.class)
                .getResponseBody();
        assertThat(caller).isNotNull();
        assertThat(caller.clientId()).isEqualTo("booking-service");
    }

    /** Kullanıcı, yönetici de olsa, servis uç noktasına giremez: SERVICE hiyerarşinin dışında. */
    @Test
    void aUserCannotCallAServiceEndpoint() {
        for (String user : new String[] {"ayse", "ada"}) {
            client.get()
                    .uri(ServiceCallTestConfiguration.PATH + "/caller")
                    .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken(user)))
                    .exchange()
                    .expectStatus()
                    .isForbidden();
        }
    }

    /** Servis bir kullanıcı değildir: müşteri uç noktası onu reddeder, kod çağırana ulaşır. */
    @Test
    void aServiceIsNotAUser() {
        assertThatThrownBy(self::customerOnly)
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.remote())
                                .extracting(RemoteError::status, RemoteError::errorCode)
                                .containsExactly(403, "PLT-SEC-0002"));
    }

    /** Karşı servisin hata kodu ve grubun adı korunur; çağıran kendi kararını verir. */
    @Test
    void theRemoteErrorKeepsItsCode() {
        assertThatThrownBy(self::conflict)
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed.remote())
                                .extracting(RemoteError::service, RemoteError::status, RemoteError::errorCode)
                                .containsExactly(ServiceCallTestConfiguration.GROUP, 409, "PLT-BUS-0003"));
    }

    /** Çağıran yakalamazsa kullanıcı 502 alır; karşı servisin kodu kullanıcıya gitmez. */
    @Test
    void anUnhandledRemoteErrorIsABadGateway() {
        client.get()
                .uri(ServiceCallTestConfiguration.PATH + "/relay")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-API-0002");
    }

    /**
     * Yavaş servis beklenmez: her deneme grubun kendi okuma süresinde (1 saniye) kesilir, platformun genel 2 saniyesinde
     * değil. Gateway'de de: Spring Cloud Gateway bütün {@code RestClient}'lara genel ayardan kurulan istek fabrikasını
     * koyar, platform grubun fabrikasını ondan sonra yeniden kurar (ADR-0041, ADR-0077). Spring'in {@code ResourceAccessException}'ı çağırana ulaşmaz: istemci
     * onu kaynağında platformun tipine çevirir (ADR-0053). Ulaşılamama yeniden denenir (ADR-0069): servis üç kez
     * çağrılır, çağıran bütçenin içinde tek bir hata görür.
     */
    @Test
    void aSlowServiceIsRetriedWithinTheBudgetAndNotWaitedFor() {
        ServiceCallTestConfiguration.SLOW_CALLS.set(0);
        long start = System.nanoTime();

        assertThatThrownBy(self::slow).satisfies(AbstractServiceCallIT::isUnreachable);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(RETRY_BUDGET);
        assertThat(ServiceCallTestConfiguration.SLOW_CALLS).hasValue(ATTEMPTS);
    }

    /**
     * Gövdesi geciken yanıt da beklenmez ve ulaşılamamakla aynıdır. Spring bu hatayı {@code ResourceAccessException}
     * olarak değil, gövdeyi çözemeyen bir {@code RestClientException} olarak atar; ayrım altındaki {@link IOException}
     * ile yapılır (ADR-0053).
     */
    @Test
    void aStalledBodyIsRetriedWithinTheBudgetAndNotWaitedFor() {
        ServiceCallTestConfiguration.STALLED_CALLS.set(0);
        long start = System.nanoTime();

        assertThatThrownBy(self::stalledBody)
                .satisfies(AbstractServiceCallIT::isUnreachable)
                .hasRootCauseInstanceOf(IOException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(RETRY_BUDGET);
        assertThat(ServiceCallTestConfiguration.STALLED_CALLS).hasValue(ATTEMPTS);
    }

    /** Kullanıcı 500 değil 502 alır: bağımlı servis zamanında yanıt veremedi (ADR-0051'in bulgusu). */
    @Test
    void aStalledBodyIsABadGateway() {
        expectBadGateway("/relay-stalled-body", PlatformErrorCodes.DOWNSTREAM_UNREACHABLE);
    }

    /** Okunamayan yanıt ayrı bir koddur: karşı servis ayakta ama sözleşmeye uymuyor (ADR-0053). */
    @Test
    void aGarbledResponseIsInvalid() {
        assertThatThrownBy(self::garbled)
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed)
                                .extracting(ApiCallException::code, ApiCallException::remote)
                                .containsExactly(PlatformErrorCodes.DOWNSTREAM_RESPONSE_INVALID, null));
    }

    /** Kullanıcı için okunamayan yanıt da 502'dir; kod ayrıdır. */
    @Test
    void aGarbledResponseIsABadGateway() {
        expectBadGateway("/relay-garbled", PlatformErrorCodes.DOWNSTREAM_RESPONSE_INVALID);
    }

    private static void isUnreachable(Throwable failure) {
        assertThat(failure)
                .isInstanceOfSatisfying(
                        ApiCallException.class,
                        failed -> assertThat(failed)
                                .extracting(ApiCallException::code, ApiCallException::remote)
                                .containsExactly(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, null));
    }

    private void expectBadGateway(String path, String code) {
        client.get()
                .uri(ServiceCallTestConfiguration.PATH + path)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ayse")))
                .exchange()
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
