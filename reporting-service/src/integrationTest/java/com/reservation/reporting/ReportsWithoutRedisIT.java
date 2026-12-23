package com.reservation.reporting;

import com.reservation.platform.test.ReservationKeycloak;
import com.reservation.platform.test.ReservationRedisContextCustomizerFactory;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Redis'e ulaşılamazken raporlar ClickHouse'tan (ADR-0085): önbellek hızlandırır, rapor ondan değil. Redis'in devresi
 * açılınca (ADR-0070) komut denenmez; rapor yine gelir. Adres kimsenin dinlemediği bir port.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            ReservationRedisContextCustomizerFactory.CONTAINER + "=false",
            "spring.data.redis.port=1",
            "spring.kafka.listener.auto-startup=false"
        })
@AutoConfigureRestTestClient
class ReportsWithoutRedisIT {

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Test
    void reportsComeFromClickHouse() {
        String orhan = ReservationKeycloak.accessToken("orhan");
        LocalDate day = LocalDate.parse("2026-12-24");
        // Devrenin açılması için on istek: önbellek her istekte okur ve yazar.
        for (int call = 0; call < 10; call++) {
            client.get()
                    .uri(uri -> uri.path("/api/v1/reports/revenue")
                            .queryParam("from", day)
                            .queryParam("to", day.plusDays(1))
                            .build())
                    .headers(headers -> headers.setBearerAuth(orhan))
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
    }
}
