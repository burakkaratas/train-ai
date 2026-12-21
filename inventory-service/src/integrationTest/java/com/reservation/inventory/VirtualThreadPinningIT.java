package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.StructuredTaskScope;
import java.util.stream.Collectors;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Sanal thread'ler taşıyıcıya pinlenmiyor (JEP 491, JDK 24+; ADR-0003, ADR-0065). İstekler sanal thread'de işlenir
 * (Tomcat, {@code spring.threads.virtual.enabled}); bir sanal thread {@code synchronized} içinde ya da yerel bir çerçevede
 * bloklanırsa taşıyıcı platform thread'ini de bloklar ("pinning"): eşzamanlılık düşer, JDK bunu JFR'ın
 * {@code jdk.VirtualThreadPinned} olayıyla bildirir. JEP 491'den önce {@code synchronized} içindeki her bekleme pinlerdi;
 * Hikari, pgjdbc ve Lettuce yolunda hâlâ pinleyen bir yer var mı, bu test ölçer.
 *
 * <p>Ölçüm: bir JFR kaydı pinning olayını eşiksiz açar; 40 adet tutma isteği paralel atılır (havuz 20 kişilik: yarısı
 * 201, yarısı 409; iki yol da PostgreSQL ve Redis'e iner); kayıt okunur. Kabul: 20 ms'den uzun pinning yok (JDK'nın
 * varsayılan eşiği; daha kısası sınıf yüklemeden gelebilir ve zararsızdır). Olayların sayısı ve en uzunu loga yazılır.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class VirtualThreadPinningIT {

    private static final Logger LOG = LoggerFactory.getLogger(VirtualThreadPinningIT.class);
    private static final String PINNED = "jdk.VirtualThreadPinned";
    private static final Duration TOLERATED = Duration.ofMillis(20);
    private static final int REQUESTS = 40;

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    final String orhan = ReservationKeycloak.accessToken("orhan");
    final String ayse = ReservationKeycloak.accessToken("ayse");

    @Test
    void parallelHoldsPinNoCarrierThread() throws Exception {
        String event = TestEvents.publishedWithStanding(client, orhan);
        // Isınma: ilk isteğin sınıf yüklemesi ve havuz bağlantıları kaydın dışında kalır.
        hold(event).expectStatus().isCreated();

        Path dump = Files.createTempFile("virtual-thread-pinning", ".jfr");
        try (Recording recording = new Recording()) {
            recording.enable(PINNED).withThreshold(Duration.ZERO).withStackTrace();
            recording.start();
            // Structured Concurrency (JEP 505): istekler bu kapsamın alt görevleri, her biri bir sanal thread'de.
            try (var scope = StructuredTaskScope.open()) {
                for (int i = 0; i < REQUESTS; i++) {
                    scope.fork(() ->
                            hold(event).returnResult(String.class).getStatus().value());
                }
                scope.join();
            }
            recording.stop();
            recording.dump(dump);
        }

        List<RecordedEvent> pinned = RecordingFile.readAllEvents(dump).stream()
                .filter(recorded -> recorded.getEventType().getName().equals(PINNED))
                .toList();
        Duration longest = pinned.stream()
                .map(RecordedEvent::getDuration)
                .max(Duration::compareTo)
                .orElse(Duration.ZERO);
        // Nerede pinlendi: olayın yığınındaki ilk çerçeve (pinleyen kod) sayılır; en sık üçü loga.
        Map<String, Long> sites = pinned.stream()
                .collect(Collectors.groupingBy(VirtualThreadPinningIT::pinningSite, Collectors.counting()));
        String topSites = sites.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .limit(3)
                .map(entry -> entry.getValue() + "x " + entry.getKey())
                .collect(Collectors.joining("; "));
        LOG.info(
                "Virtual thread pinning: {} event(s) in {} requests, longest {} ms, sites: {}",
                pinned.size(),
                REQUESTS,
                longest.toMillis(),
                topSites);
        Files.deleteIfExists(dump);

        assertThat(pinned)
                .as(
                        "20 ms'den uzun pinning yok; en uzun olay: %s",
                        pinned.stream()
                                .max((a, b) -> a.getDuration().compareTo(b.getDuration()))
                                .map(RecordedEvent::toString)
                                .orElse("yok"))
                .allSatisfy(recorded -> assertThat(recorded.getDuration()).isLessThanOrEqualTo(TOLERATED));
    }

    /** Yığının tepesinden aşağı, JDK'nın sanal thread iç çerçevelerini atlayıp ilk anlamlı çerçeve. */
    private static String pinningSite(RecordedEvent recorded) {
        RecordedStackTrace stack = recorded.getStackTrace();
        if (stack == null) {
            return "(yığın yok)";
        }
        return stack.getFrames().stream()
                .map(frame -> frame.getMethod().getType().getName() + "."
                        + frame.getMethod().getName())
                .filter(name -> !name.startsWith("java.lang.VirtualThread") && !name.startsWith("jdk.internal.vm."))
                .findFirst()
                .orElse("(yalnızca JDK iç çerçeveleri)");
    }

    private RestTestClient.ResponseSpec hold(String event) {
        return client.post()
                .uri("/api/v1/events/{id}/sections/SAHA/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("quantity", 1))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange();
    }
}
