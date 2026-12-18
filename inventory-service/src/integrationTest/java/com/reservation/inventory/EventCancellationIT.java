package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.domain.EventCancelled;
import com.reservation.platform.test.ReservationKeycloak;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Etkinlik iptali ve Redis'teki tutmalar (ADR-0043): gerçek sunucu, Keycloak, PostgreSQL, Redis. Tutmalar iptal
 * commit edildikten sonra silinir; iptal geri alınırsa yerinde kalır.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class EventCancellationIT {

    record Slot(String id) {}

    record Slots(List<Slot> slots) {}

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    FailingCommit failingCommit;

    final String orhan = ReservationKeycloak.accessToken("orhan");
    final String ayse = ReservationKeycloak.accessToken("ayse");

    String cancelled;
    String other;

    @BeforeEach
    void twoEventsWithHolds() {
        failingCommit.event.set("");
        cancelled = withHolds();
        other = withHolds();
    }

    @Test
    void theHoldsLeaveRedisAfterTheCancellation() {
        assertThat(keysOf(cancelled)).isNotEmpty();
        int othersKeys = keysOf(other).size();

        cancel(cancelled).expectStatus().isOk();

        assertThat(keysOf(cancelled)).isEmpty();
        assertThat(keysOf(other)).hasSize(othersKeys);
        // Liste ve boş yer artık iptal edilen etkinliğin tutmalarını göstermez.
        hold(ayse, cancelled).expectStatus().isEqualTo(409);
    }

    /**
     * İptal commit edilirken düşer (testin kendi dinleyicisi, commit'ten önce): iptal geri alınır, tutmalar Redis'te
     * kalır. Dinleyici {@code AFTER_COMMIT} değil de {@code @EventListener} olsaydı tutmalar iptal geri alınsa da
     * silinirdi.
     */
    @Test
    void aRolledBackCancellationLeavesTheHolds() {
        Set<String> before = keysOf(cancelled);
        failingCommit.event.set(cancelled);

        cancel(cancelled).expectStatus().isEqualTo(500);

        client.get()
                .uri("/api/v1/events/{id}", cancelled)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("PUBLISHED");
        assertThat(keysOf(cancelled)).isEqualTo(before);
    }

    private String withHolds() {
        String event = TestEvents.publishedWithStanding(client, orhan);
        Slots slots = client.get()
                .uri("/api/v1/events/{id}/sections/A/slots", event)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Slots.class)
                .returnResult()
                .getResponseBody();
        assertThat(slots).isNotNull();
        client.post()
                .uri("/api/v1/events/{id}/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "slotIds",
                        List.of(slots.slots().get(0).id(), slots.slots().get(1).id())))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isCreated();
        hold(ayse, event).expectStatus().isCreated();
        return event;
    }

    private RestTestClient.ResponseSpec hold(String token, String event) {
        return client.post()
                .uri("/api/v1/events/{id}/sections/SAHA/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("quantity", 3))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private RestTestClient.ResponseSpec cancel(String event) {
        return client.post()
                .uri("/api/v1/events/{id}/cancel", event)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange();
    }

    /**
     * Etkinliğin Redis anahtarları: slot ve adet tutmaları, sayaçlar. {@code SCAN}: servisin ACL kullanıcısına
     * {@code KEYS} yasak (ADR-0029, @dangerous).
     */
    private Set<String> keysOf(String event) {
        Set<String> keys = new HashSet<>();
        try (Cursor<String> cursor = redis.scan(ScanOptions.scanOptions()
                .match("inventory:hold:{" + event + "}:*")
                .count(500)
                .build())) {
            cursor.forEachRemaining(keys::add);
        }
        return keys;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Commit {
        @Bean
        FailingCommit failingCommit() {
            return new FailingCommit();
        }
    }

    /** Seçilen etkinliğin iptali commit edilmeden hemen önce düşer: işlem geri alınır. */
    static final class FailingCommit {
        final AtomicReference<String> event = new AtomicReference<>("");

        @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
        void on(EventCancelled cancelled) {
            if (cancelled.eventId().value().toString().equals(event.get())) {
                throw new IllegalStateException("commit fails for the test");
            }
        }
    }
}
