package com.reservation.inventory.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.reservation.inventory.application.port.in.EventCommands;
import com.reservation.inventory.application.port.in.EventCommands.CreateEventCommand;
import com.reservation.inventory.application.port.in.EventQueries;
import com.reservation.inventory.application.port.in.EventQueries.EventPage;
import com.reservation.inventory.application.port.in.EventQueries.SectionSlots;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SectionPrice;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotStatus;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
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

    static final UUID ORHAN_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    static final EventId ID = EventId.parse("019b1c3e-7a2f-7c41-9e0a-3f5d8b2a1c77");
    static final ResourceId RESOURCE = new ResourceId(UUID.fromString("019b1c3e-0000-7000-8000-000000000001"));
    static final String BODY = """
            {"name":"Konser","resourceId":"019b1c3e-0000-7000-8000-000000000001","startsAt":"2027-01-15T19:00:00Z",
             "endsAt":"2027-01-15T21:00:00Z","prices":[{"section":"A","amount":750.5,"currency":"TRY"}]}
            """;
    static final Event EVENT = new Event(
            ID,
            new ProviderId(ORHAN_ID),
            "Konser",
            RESOURCE,
            Instant.parse("2027-01-15T19:00:00Z"),
            Instant.parse("2027-01-15T21:00:00Z"),
            Map.of(new SectionCode("A"), Money.of(new BigDecimal("750"), "TRY")),
            EventStatus.DRAFT,
            3);

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    EventCommands commands;

    @MockitoBean
    EventQueries queries;

    /**
     * Keycloak'a gitmeden, rolü belli bir kullanıcı. {@code jwt()} bizim rol çeviricimizi çalıştırmaz: yetki
     * ({@code ROLE_...}) ve {@code AuthenticatedUser}'ın okuduğu {@code realm_access} claim'i ayrı ayrı verilir.
     */
    static JwtRequestPostProcessor user(UUID id, String role) {
        return jwt().jwt(token -> token.subject(id.toString())
                        .claim("preferred_username", role.toLowerCase(Locale.ROOT))
                        .claim("realm_access", Map.of("roles", List.of(role))))
                .authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }

    static JwtRequestPostProcessor provider() {
        return user(ORHAN_ID, "PROVIDER");
    }

    static JwtRequestPostProcessor customer() {
        return user(UUID.fromString("44444444-4444-4444-8444-444444444444"), "CUSTOMER");
    }

    @Test
    void createReturns201WithLocation() {
        given(commands.create(any(), any())).willReturn(EVENT);

        assertThat(mvc.post()
                        .with(provider())
                        .uri("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .hasStatus(201)
                .hasHeader("Location", "http://localhost/api/v1/events/" + ID)
                .bodyJson()
                .hasPathSatisfying("$.status", v -> assertThat(v).isEqualTo("DRAFT"))
                // Jackson 3: Instant varsayılan olarak ISO-8601 metin (Jackson 2'de sayıydı)
                .hasPathSatisfying("$.startsAt", v -> assertThat(v).isEqualTo("2027-01-15T19:00:00Z"))
                .hasPathSatisfying("$.endsAt", v -> assertThat(v).isEqualTo("2027-01-15T21:00:00Z"))
                .hasPathSatisfying("$.prices[0].section", v -> assertThat(v).isEqualTo("A"))
                .hasPathSatisfying(
                        "$.prices[0].price.currency", v -> assertThat(v).isEqualTo("TRY"));

        // Tutar BigDecimal olarak, kayıpsız: 750.5 -> 750.50 TRY.
        ArgumentCaptor<CreateEventCommand> command = ArgumentCaptor.forClass(CreateEventCommand.class);
        then(commands).should().create(command.capture(), any());
        assertThat(command.getValue().resourceId()).isEqualTo(RESOURCE);
        assertThat(command.getValue().endsAt()).isEqualTo(Instant.parse("2027-01-15T21:00:00Z"));
        assertThat(command.getValue().prices())
                .containsExactly(new SectionPrice(new SectionCode("A"), Money.of(new BigDecimal("750.50"), "TRY")));
    }

    /** Fiyat {@code 750.00} olarak yazılır: sayı, kuruşuyla. */
    @Test
    void sectionSlotsCarryThePriceOnce() {
        given(queries.slots(eq(ID), eq(new SectionCode("A")), any()))
                .willReturn(new SectionSlots(
                        new SectionCode("A"),
                        Money.of(new BigDecimal("750"), "TRY"),
                        List.of(new EventSlot(
                                new SlotId(ORHAN_ID), new SectionCode("A"), "12", 7, SlotStatus.AVAILABLE))));

        assertThat(mvc.get().with(customer()).uri("/api/v1/events/{id}/sections/A/slots", ID))
                .hasStatusOk()
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"section":"A","price":{"amount":750.00,"currency":"TRY"},
                         "slots":[{"id":"11111111-1111-4111-8111-111111111111","row":"12","number":7,"status":"AVAILABLE"}]}
                        """);
    }

    @Test
    void invalidBodyIsRejectedBeforeReachingTheUseCase() {
        assertThat(mvc.post()
                        .with(provider())
                        .uri("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"","startsAt":"2027-01-15T19:00:00Z","prices":[]}
                                """))
                .hasStatus(400)
                .bodyJson()
                .extractingPath("$.errors[*].field")
                .asArray()
                .containsExactlyInAnyOrder("name", "resourceId", "endsAt", "prices");
        verifyNoInteractions(commands);
    }

    @Test
    void getReturns404ForUnknownEvent() {
        given(queries.get(eq(ID), any())).willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", ID));

        assertThat(mvc.get().with(customer()).uri("/api/v1/events/{id}", ID))
                .hasStatus(404)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-BUS-0001");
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
        assertThat(mvc.get().with(customer()).uri("/api/v9/events/{id}", ID)).hasStatus(400);
        verifyNoInteractions(queries);
    }

    /**
     * Eşleme {@code v{version}}: tek geçerli adres {@code /api/v1}. Eskiden ({@code {version}}) {@code /api/1} ve
     * {@code /api/V1} de aynı kaynağa çıkıyordu; OpenAPI belgesi bunu ortaya çıkardı (ADR-0015).
     */
    @ParameterizedTest
    @ValueSource(strings = {"/api/1/events/{id}", "/api/V1/events/{id}"})
    void versionWithoutLowercasePrefixIsNotAnAlias(String path) {
        assertThat(mvc.get().with(customer()).uri(path, ID))
                .hasStatus(404)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("PLT-VAL-0005");
        verifyNoInteractions(queries);
    }

    @Test
    void businessRuleViolationIsConflict() {
        given(commands.publish(eq(ID), any(), any()))
                .willThrow(new BusinessException(Reason.CONFLICT, "INV-BUS-0002", "PUBLISHED"));

        assertThat(mvc.post().with(provider()).uri("/api/v1/events/{id}/publish", ID))
                .hasStatus(409)
                .bodyJson()
                .extractingPath("$.detail")
                .isEqualTo("Sadece taslak etkinlik yayınlanabilir; etkinliğin durumu: PUBLISHED");
    }

    // --- Sürüm (ADR-0028) ---

    @Test
    void singleEventCarriesItsVersionAsEtag() {
        given(queries.get(eq(ID), any())).willReturn(EVENT);

        assertThat(mvc.get().with(customer()).uri("/api/v1/events/{id}", ID))
                .hasStatusOk()
                .hasHeader(HttpHeaders.ETAG, "\"3\"")
                .bodyJson()
                .extractingPath("$.version")
                .isEqualTo(3);
    }

    /** If-Match başlığı komuta sürüm olarak ulaşır; karşılaştırmayı use case yapar. */
    @Test
    void ifMatchReachesTheCommand() {
        given(commands.cancel(eq(ID), any(), any())).willReturn(EVENT);

        assertThat(mvc.post()
                        .with(provider())
                        .uri("/api/v1/events/{id}/cancel", ID)
                        .header(HttpHeaders.IF_MATCH, "\"3\""))
                .hasStatusOk();

        ArgumentCaptor<ExpectedVersion> expected = ArgumentCaptor.forClass(ExpectedVersion.class);
        then(commands).should().cancel(eq(ID), expected.capture(), any());
        assertThat(expected.getValue().matches(3)).isTrue();
        assertThat(expected.getValue().matches(2)).isFalse();
    }

    @Test
    void staleVersionIsPreconditionFailed() {
        given(commands.publish(eq(ID), any(), any()))
                .willThrow(new BusinessException(Reason.PRECONDITION_FAILED, "PLT-BUS-0002", "\"2\"", "\"3\""));

        assertThat(mvc.post()
                        .with(provider())
                        .uri("/api/v1/events/{id}/publish", ID)
                        .header(HttpHeaders.IF_MATCH, "\"2\""))
                .hasStatus(412)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("PLT-BUS-0002");
    }

    @Test
    void commandOnUnknownEventIs404() {
        given(commands.cancel(eq(ID), any(), any()))
                .willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", ID));

        assertThat(mvc.post().with(provider()).uri("/api/v1/events/{id}/cancel", ID))
                .hasStatus(404);
    }

    /** ADR-0098: sahip token'dan; istekteki providerId okunmaz. */
    @Test
    void mineListsTheEventsOfTheTokensUser() {
        given(queries.listOwned(ID, 5, Requester.user(ORHAN_ID))).willReturn(new EventPage(List.of(EVENT), null));

        assertThat(mvc.get()
                        .with(provider())
                        .uri(
                                "/api/v1/events?mine=true&limit=5&after={after}&providerId=22222222-2222-4222-8222-222222222222",
                                ID))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.items[0].status")
                .isEqualTo("DRAFT");
        then(queries).should(never()).list(any(), anyInt(), any());
    }

    @Test
    void limitIsValidated() {
        assertThat(mvc.get().with(customer()).uri("/api/v1/events?limit=1000"))
                .hasStatus(400)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("PLT-VAL-0001");
    }

    // --- Yetki (ADR-0014) ---

    @Test
    void customerCannotCreateEvent() {
        assertThat(mvc.post()
                        .with(customer())
                        .uri("/api/v1/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .hasStatus(403)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("PLT-SEC-0002");
        verifyNoInteractions(commands);
    }

    /** Rol hiyerarşisi: ADMIN, PROVIDER isteyen uç noktaya da girer. */
    @Test
    void adminCanDoWhatProviderCan() {
        given(commands.cancel(eq(ID), any(), any())).willReturn(EVENT);

        assertThat(mvc.post()
                        .with(user(UUID.fromString("33333333-3333-4333-8333-333333333333"), "ADMIN"))
                        .uri("/api/v1/events/{id}/cancel", ID))
                .hasStatusOk();
    }

    /** Controller kimliği token'dan alır ve domain'in kavramına çevirir: sahiplik kararını domain verir. */
    @Test
    void requesterComesFromTheToken() {
        given(commands.cancel(eq(ID), any(), any())).willReturn(EVENT);

        assertThat(mvc.post().with(provider()).uri("/api/v1/events/{id}/cancel", ID))
                .hasStatusOk();
        then(commands).should().cancel(ID, ExpectedVersion.any(), Requester.user(ORHAN_ID));
    }

    @Test
    void foreignEventIsForbidden() {
        given(commands.cancel(eq(ID), any(), any()))
                .willThrow(new BusinessException(Reason.ACCESS_DENIED, "INV-BUS-0004", ID));

        // Rol reddinden (PLT-SEC-0002) errorCode ile ayrılır.
        assertThat(mvc.post().with(provider()).uri("/api/v1/events/{id}/cancel", ID))
                .hasStatus(403)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-BUS-0004");
    }
}
