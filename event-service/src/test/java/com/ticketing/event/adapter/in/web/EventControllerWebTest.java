package com.ticketing.event.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.ticketing.event.application.port.in.EventCommands;
import com.ticketing.event.application.port.in.EventQueries;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventStatus;
import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Web slice testi: sadece HTTP çevirisi test edilir (URL, sürüm, durum kodu, JSON, doğrulama).
 *
 * <p>YENİ (Framework 6.2 / Boot 4): {@link MockitoBean}. Boot 4'te kaldırılan {@code @MockBean}'in yerini alır;
 * Spring Boot'un değil Spring Framework'ün test modülündedir. Giriş portları sahte (mock): use case mantığı
 * burada test edilmez, o {@code EventServiceTest}'in işi.
 */
@WebMvcTest(EventController.class)
class EventControllerWebTest {

    static final EventId ID = EventId.parse("019b1c3e-7a2f-7c41-9e0a-3f5d8b2a1c77");
    static final Event EVENT =
            new Event(ID, "Konser", "Ankara Arena", Instant.parse("2027-01-15T19:00:00Z"), 500, EventStatus.DRAFT);

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    EventCommands commands;

    @MockitoBean
    EventQueries queries;

    @Test
    void createReturns201WithLocation() {
        given(commands.create(any())).willReturn(EVENT);

        assertThat(mvc.post()
                        .with(jwt())
                        .uri("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Konser","venue":"Ankara Arena","startsAt":"2027-01-15T19:00:00Z","capacity":500}
                                """))
                .hasStatus(201)
                .hasHeader("Location", "http://localhost/api/v1/events/" + ID)
                .bodyJson()
                .hasPathSatisfying("$.status", v -> assertThat(v).isEqualTo("DRAFT"))
                // Jackson 3: Instant varsayılan olarak ISO-8601 metin (Jackson 2'de sayıydı)
                .hasPathSatisfying("$.startsAt", v -> assertThat(v).isEqualTo("2027-01-15T19:00:00Z"));
    }

    @Test
    void invalidBodyIsRejectedBeforeReachingTheUseCase() {
        assertThat(mvc.post()
                        .with(jwt())
                        .uri("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"","venue":"Ankara","startsAt":"2027-01-15T19:00:00Z","capacity":0}
                                """))
                .hasStatus(400);
        verifyNoInteractions(commands);
    }

    @Test
    void getReturns404ForUnknownEvent() {
        given(queries.find(ID)).willReturn(Optional.empty());

        assertThat(mvc.get().with(jwt()).uri("/api/v1/events/{id}", ID)).hasStatus(404);
    }

    /**
     * Güvenlik zinciri slice testinde de çalışır (ADR-0013): platform-starter kendini {@code @WebMvcTest}'e de ekler.
     * Diğer testlerdeki {@code with(jwt())}, Keycloak'a gitmeden doğrulanmış bir token varmış gibi davranır.
     */
    @Test
    void requestWithoutTokenIsRejectedBeforeReachingTheController() {
        assertThat(mvc.get().uri("/api/v1/events/{id}", ID)).hasStatus(401);
        verifyNoInteractions(queries);
    }

    @Test
    void unsupportedVersionIsRejected() {
        assertThat(mvc.get().with(jwt()).uri("/api/v9/events/{id}", ID)).hasStatus(400);
        verifyNoInteractions(queries);
    }

    @Test
    void businessRuleViolationIsConflict() {
        given(commands.publish(ID)).willThrow(new IllegalStateException("Sadece taslak etkinlik yayınlanabilir"));

        assertThat(mvc.post().with(jwt()).uri("/api/v1/events/{id}/publish", ID))
                .hasStatus(409);
    }

    @Test
    void commandOnUnknownEventIs404() {
        given(commands.cancel(ID)).willThrow(new NoSuchElementException("yok"));

        assertThat(mvc.post().with(jwt()).uri("/api/v1/events/{id}/cancel", ID)).hasStatus(404);
    }

    @Test
    void limitIsValidated() {
        assertThat(mvc.get().with(jwt()).uri("/api/v1/events?limit=1000")).hasStatus(400);
    }
}
