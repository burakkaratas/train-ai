package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.test.ServiceCallTestConfiguration.Caller;
import com.reservation.platform.test.ServiceCallTestConfiguration.SelfClient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;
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
import org.springframework.web.client.ResourceAccessException;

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

    /** Yavaş uç noktanın süresi; platformun okuma zaman aşımından (2 saniye) uzun. */
    static final long SLOW_MILLIS = 3_000;

    private static final int PORT = freePort();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("server.port", () -> PORT);
        registry.add(
                "spring.http.serviceclient." + ServiceCallTestConfiguration.GROUP + ".base-url",
                () -> "http://localhost:" + PORT);
    }

    @Autowired
    private SelfClient self;

    @Autowired
    private RestTestClient client;

    @Value("${spring.application.name}")
    private String application;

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
     * Yavaş servis beklenmez: platformun okuma zaman aşımı (2 saniye). Grubun kendi ayarı değil, genel ayar: gateway'de
     * Spring Cloud Gateway bütün {@code RestClient}'lara genel ayardan kurulan istek fabrikasını koyar, grup ayarı
     * orada geçmez (ADR-0041).
     */
    @Test
    void aSlowServiceIsNotWaitedFor() {
        long start = System.nanoTime();

        assertThatThrownBy(self::slow).isInstanceOf(ResourceAccessException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofMillis(SLOW_MILLIS));
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
