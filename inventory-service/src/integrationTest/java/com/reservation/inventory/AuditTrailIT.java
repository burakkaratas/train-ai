package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Sağlayıcının komutları denetim kaydı bırakır (ADR-0088), gerçek kullanıcılarla: orhan ve zeynep PROVIDER, ayse
 * CUSTOMER (realm dosyası). Kayıt use case'in transaction'ında (JPA), platformun tablosunda ({@code audit_event}).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class AuditTrailIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    /** Tanımlama, oluşturma, yayınlama: her biri bir {@code success}, önce ve sonra hâliyle. */
    @Test
    void theProvidersCommandsAreRecordedWithTheirChange() {
        String orhan = ReservationKeycloak.accessToken("orhan");
        UUID resource = TestEvents.resource(client, orhan);
        String event = TestEvents.create(client, orhan, resource);
        command(event, "/publish", "orhan", 200);

        assertThat(records(resource.toString()))
                .containsExactly(new Row("orhan", "resource.define", "resource", "success", null));
        assertThat(records(event))
                .containsExactly(
                        new Row("orhan", "event.create", "event", "success", null),
                        new Row("orhan", "event.publish", "event", "success", null));
        assertThat(jdbc.sql("""
                        select before_state ->> 'status' || '>' || (after_state ->> 'status')
                        from audit_event where target_id = :id and action = 'event.publish'""").param("id", event).query(String.class).single())
                .isEqualTo("DRAFT>PUBLISHED");
    }

    /**
     * Kuralın reddi {@code failure} olarak kalır, kimin denediğiyle: başkasının etkinliği (403) ve göremediği taslak
     * (404). Rolü olmayanın denemesi (müşteri) denetime değil güvenlik loguna düşer: kapıdan geçmedi.
     */
    @Test
    void rejectedAttemptsAreRecordedAsFailures() {
        String orhan = ReservationKeycloak.accessToken("orhan");
        String draft = TestEvents.create(client, orhan, TestEvents.resource(client, orhan));
        command(draft, "/publish", "zeynep", 404);
        command(draft, "/publish", "ayse", 403);
        command(draft, "/publish", "orhan", 200);
        command(draft, "/cancel", "zeynep", 403);

        assertThat(records(draft))
                .containsExactly(
                        new Row("orhan", "event.create", "event", "success", null),
                        new Row("zeynep", "event.publish", "event", "failure", "INV-BUS-0001"),
                        new Row("orhan", "event.publish", "event", "success", null),
                        new Row("zeynep", "event.cancel", "event", "failure", "INV-BUS-0004"));
    }

    /**
     * Yönetici kaydı API'den okur (ADR-0089): en yeniden eskiye, önce ve sonra JSON olarak. Sağlayıcı kendi etkinliğinin
     * kaydını bile okuyamaz: kayıt yöneticinin aracı.
     */
    @Test
    void theAdminReadsTheTimelineNewestFirst() {
        String orhan = ReservationKeycloak.accessToken("orhan");
        String draft = TestEvents.create(client, orhan, TestEvents.resource(client, orhan));
        command(draft, "/publish", "orhan", 200);
        command(draft, "/cancel", "zeynep", 403);

        client.get()
                .uri("/api/v1/admin/audit-events?targetType=event&targetId=" + draft)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ada")))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[*].action")
                .isEqualTo(List.of("event.cancel", "event.publish", "event.create"))
                .jsonPath("$[0].outcome")
                .isEqualTo("failure")
                .jsonPath("$[0].errorCode")
                .isEqualTo("INV-BUS-0004")
                .jsonPath("$[0].actorName")
                .isEqualTo("zeynep")
                .jsonPath("$[1].before.status")
                .isEqualTo("DRAFT")
                .jsonPath("$[1].after.status")
                .isEqualTo("PUBLISHED");
        client.get()
                .uri("/api/v1/admin/audit-events?targetType=event&targetId=" + draft)
                .headers(headers -> headers.setBearerAuth(orhan))
                .exchange()
                .expectStatus()
                .isForbidden();
        client.get()
                .uri("/api/v1/admin/audit-events?targetType=event")
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken("ada")))
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    private List<@Nullable Row> records(String targetId) {
        return jdbc.sql("""
                        select actor_name, action, target_type, outcome, error_code
                        from audit_event where target_id = :id order by id""").param("id", targetId).query(Row.class).list();
    }

    private void command(String event, String suffix, String username, int expected) {
        client.post()
                .uri("/api/v1/events/" + event + suffix)
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken(username)))
                .exchange()
                .expectStatus()
                .isEqualTo(expected);
    }

    record Row(
            String actorName,
            String action,
            String targetType,
            String outcome,
            @Nullable String errorCode) {}
}
