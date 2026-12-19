package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.redis.RetryingSubscriptionStarter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Redis'e ulaşılamazken servis açılır (ADR-0033). Redis kullanan her serviste tek satırlık bir alt sınıfla çalışır:
 *
 * <pre>{@code
 * class StartsWithoutRedisIT extends AbstractStartsWithoutRedisIT {}
 * }</pre>
 *
 * <p>Redis kapalıyken hata yanıtları ve slot tutma tabloyla çalışır (ADR-0030, ADR-0032), ama servis açılırken hata
 * kataloğunun duyuru aboneliği kurulamıyor, Spring uygulamayı kapatıyordu. Yük testinde Redis durdurulup servis yeniden
 * başlatılınca görüldü. Şimdi abonelik arka planda yeniden denenir; servis istek alır, sağlık durumu Redis yüzünden
 * {@code DOWN} (503) döner.
 *
 * <p>Adres kimsenin dinlemediği bir port: test container'ı bağlanmaz ({@link
 * ReservationRedisContextCustomizerFactory#CONTAINER}).
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {ReservationRedisContextCustomizerFactory.CONTAINER + "=false", "spring.data.redis.port=1"})
@AutoConfigureRestTestClient
public abstract class AbstractStartsWithoutRedisIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    private RestTestClient client;

    @Autowired
    private RetryingSubscriptionStarter subscription;

    @Autowired
    private Environment environment;

    @Test
    void theServiceStartsAndRetriesTheSubscription() {
        assertThat(subscription.isRunning()).isTrue();
        assertThat(subscription.isSubscribed()).isFalse();
    }

    /** İstek alır; sağlık denetimi Redis'i görür, durumu saklamaz. */
    @Test
    void healthIsDownBecauseOfRedis() {
        client.get()
                .uri("/actuator/health")
                .exchange()
                .expectStatus()
                .isEqualTo(503)
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("DOWN");
    }

    /**
     * Genel sağlık DOWN olsa da kopya hazır kalır (ADR-0050): readiness'ta Redis yok, servis Redis'siz yolla çalışır
     * (ADR-0032). Kubernetes trafiği kesmez, liveness kopyayı yeniden başlatmaz. Readiness veritabanını bekler.
     */
    @Test
    void probesStayUpWithoutRedis() {
        client.get().uri("/actuator/health/liveness").exchange().expectStatus().isOk();
        client.get()
                .uri("/actuator/health/readiness")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("UP");
        assertThat(environment.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,db");
    }
}
