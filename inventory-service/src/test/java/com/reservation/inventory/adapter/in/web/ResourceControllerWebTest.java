package com.reservation.inventory.adapter.in.web;

import static com.reservation.inventory.adapter.in.web.EventControllerWebTest.ORHAN_ID;
import static com.reservation.inventory.adapter.in.web.EventControllerWebTest.customer;
import static com.reservation.inventory.adapter.in.web.EventControllerWebTest.provider;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;

import com.reservation.inventory.application.port.in.ResourceCommands;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.application.port.in.ResourceQueries;
import com.reservation.inventory.application.port.in.ResourceQueries.ResourcePage;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Kaynak API'sinin HTTP çevirisi (ADR-0031, kapatma ADR-0094). Kurallar domain'de: {@code ResourceTest}. */
@WebMvcTest(ResourceController.class)
class ResourceControllerWebTest {

    static final ResourceId ID = new ResourceId(UUID.fromString("019b1c3e-0000-7000-8000-000000000001"));
    static final List<Section> SECTIONS =
            List.of(new Section(new SectionCode("A"), List.of(new SlotRow("1", 20), new SlotRow("2", 22))));
    static final Resource RESOURCE =
            new Resource(ID, new ProviderId(ORHAN_ID), "Ankara Arena", SECTIONS, Duration.ofMinutes(30), null, null);
    static final String BODY = """
            {"name":"Ankara Arena","turnoverMinutes":30,
             "sections":[{"code":"A","rows":[{"label":"1","slots":20},{"label":"2","slots":22}]}]}
            """;

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    ResourceCommands commands;

    @MockitoBean
    ResourceQueries queries;

    @Test
    void defineReturns201WithTheSlotPlan() {
        given(commands.define(any(), any())).willReturn(RESOURCE);

        assertThat(mvc.post()
                        .with(provider())
                        .uri("/api/v1/resources")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .hasStatus(201)
                .hasHeader("Location", "http://localhost/api/v1/resources/" + ID)
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"name":"Ankara Arena","slots":42,"turnoverMinutes":30,
                         "sections":[{"code":"A","slots":42,"rows":[{"label":"1","slots":20},{"label":"2","slots":22}]}]}
                        """);
        then(commands)
                .should()
                .define(
                        new DefineResourceCommand("Ankara Arena", SECTIONS, Duration.ofMinutes(30), null),
                        Requester.user(ORHAN_ID));
    }

    @Test
    void customerCannotDefineAResource() {
        assertThat(mvc.post()
                        .with(customer())
                        .uri("/api/v1/resources")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .hasStatus(403);
        verifyNoInteractions(commands);
    }

    /** Kural ihlali domain'den gelir; burada yalnızca 400'e çevrildiği görülür. */
    @Test
    void anInvalidLayoutIsRejected() {
        assertThat(mvc.post()
                        .with(provider())
                        .uri("/api/v1/resources")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Kaynak","sections":[{"code":"A","rows":[{"label":"1","slots":201}]}]}
                                """))
                .hasStatus(400)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-VAL-0010");
        verifyNoInteractions(commands);
    }

    @Test
    void unknownResourceIs404() {
        given(queries.get(ID)).willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0006", ID.value()));

        assertThat(mvc.get().with(customer()).uri("/api/v1/resources/{id}", ID))
                .hasStatus(404)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-BUS-0006");
    }

    /** Hazırlık süresi verilmezse 0: kaynağın arka arkaya etkinlikleri arasında boşluk gerekmez. */
    @Test
    void theTurnoverDefaultsToZero() {
        given(commands.define(any(), any())).willReturn(RESOURCE);

        assertThat(mvc.post()
                        .with(provider())
                        .uri("/api/v1/resources")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Arena","sections":[{"code":"A","rows":[{"label":"1","slots":20},{"label":"2","slots":22}]}]}
                                """))
                .hasStatus(201);
        then(commands)
                .should()
                .define(new DefineResourceCommand("Arena", SECTIONS, Duration.ZERO, null), Requester.user(ORHAN_ID));
    }

    /** Keşfet (ADR-0097): müşteri açık kaynakları sayfa sayfa listeler; rentable=true servise iletilir. */
    @Test
    void listReturnsAPageWithACursor() {
        given(queries.list(null, 20, false)).willReturn(new ResourcePage(List.of(RESOURCE), ID));

        assertThat(mvc.get().with(customer()).uri("/api/v1/resources"))
                .hasStatus(200)
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"items":[{"id":"019b1c3e-0000-7000-8000-000000000001","name":"Ankara Arena","slots":42}],
                         "next":"019b1c3e-0000-7000-8000-000000000001"}
                        """);

        given(queries.list(ID, 5, true)).willReturn(new ResourcePage(List.of(), null));
        assertThat(mvc.get().with(customer()).uri("/api/v1/resources?limit=5&after={after}&rentable=true", ID))
                .hasStatus(200)
                .bodyJson()
                .isLenientlyEqualTo("{\"items\":[]}");
    }

    /** ADR-0098: sahip token'dan. */
    @Test
    void mineListsTheResourcesOfTheTokensUser() {
        given(queries.listOwned(null, 20, false, Requester.user(ORHAN_ID)))
                .willReturn(new ResourcePage(List.of(RESOURCE), null));

        assertThat(mvc.get().with(provider()).uri("/api/v1/resources?mine=true"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.items[0].name")
                .isEqualTo("Ankara Arena");
        then(queries).should(never()).list(any(), anyInt(), anyBoolean());
    }

    @Test
    void listRejectsALimitOutOfRange() {
        assertThat(mvc.get().with(customer()).uri("/api/v1/resources?limit=0"))
                .hasStatus(400)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("PLT-VAL-0001");
        verifyNoInteractions(queries);
    }

    /** Program (ADR-0036, ADR-0037): türü, etkinlikse kimliği ve adı, kendi aralığı ve kaynağın yeniden boşaldığı an. */
    @Test
    void theScheduleListsTheOccupations() {
        Instant from = Instant.parse("2027-01-15T00:00:00Z");
        Instant to = Instant.parse("2027-01-16T00:00:00Z");
        EventId event = EventId.parse("019b1c3e-7a2f-7c41-9e0a-3f5d8b2a1c77");
        given(queries.schedule(ID, from, to))
                .willReturn(List.of(
                        Occupation.event(
                                event,
                                "Matine",
                                new TimeRange(
                                        Instant.parse("2027-01-15T14:00:00Z"), Instant.parse("2027-01-15T16:00:00Z")),
                                new TimeRange(
                                        Instant.parse("2027-01-15T14:00:00Z"), Instant.parse("2027-01-15T16:30:00Z"))),
                        Occupation.hold(
                                new TimeRange(
                                        Instant.parse("2027-01-15T18:00:00Z"), Instant.parse("2027-01-15T19:00:00Z")),
                                new TimeRange(
                                        Instant.parse("2027-01-15T18:00:00Z"),
                                        Instant.parse("2027-01-15T19:30:00Z")))));

        assertThat(mvc.get().with(customer()).uri("/api/v1/resources/{id}/schedule?from={from}&to={to}", ID, from, to))
                .hasStatus(200)
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"resourceId":"019b1c3e-0000-7000-8000-000000000001",
                         "from":"2027-01-15T00:00:00Z","to":"2027-01-16T00:00:00Z",
                         "entries":[{"kind":"EVENT","eventId":"019b1c3e-7a2f-7c41-9e0a-3f5d8b2a1c77","name":"Matine",
                                     "startsAt":"2027-01-15T14:00:00Z","endsAt":"2027-01-15T16:00:00Z",
                                     "occupiedUntil":"2027-01-15T16:30:00Z"},
                                    {"kind":"HOLD","startsAt":"2027-01-15T18:00:00Z","endsAt":"2027-01-15T19:00:00Z",
                                     "occupiedUntil":"2027-01-15T19:30:00Z"}]}
                        """);
    }

    /** Kapatma (ADR-0094): sahibi kapatır, kaynak kapanış anıyla döner; müşteri kapatamaz; ikinci kapatma 409. */
    @Test
    void closeReturnsTheClosedResourceOnceAndOnlyToProviders() {
        Instant at = Instant.parse("2027-01-15T12:00:00Z");
        given(commands.close(ID, Requester.user(ORHAN_ID)))
                .willReturn(new Resource(
                        ID, new ProviderId(ORHAN_ID), "Ankara Arena", SECTIONS, Duration.ofMinutes(30), null, at))
                .willThrow(new BusinessException(Reason.CONFLICT, "INV-BUS-0023", ID.value(), at));

        assertThat(mvc.post().with(provider()).uri("/api/v1/resources/{id}/close", ID))
                .hasStatus(200)
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"id":"019b1c3e-0000-7000-8000-000000000001","name":"Ankara Arena","closedAt":"2027-01-15T12:00:00Z"}
                        """);
        assertThat(mvc.post().with(provider()).uri("/api/v1/resources/{id}/close", ID))
                .hasStatus(409)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-BUS-0023");
        assertThat(mvc.post().with(customer()).uri("/api/v1/resources/{id}/close", ID))
                .hasStatus(403);
        then(commands).should(times(2)).close(ID, Requester.user(ORHAN_ID));
    }

    /** {@code from} ve {@code to} zorunlu. */
    @Test
    void theScheduleNeedsAWindow() {
        assertThat(mvc.get().with(customer()).uri("/api/v1/resources/{id}/schedule?from=2027-01-15T00:00:00Z", ID))
                .hasStatus(400);
        verifyNoInteractions(queries);
    }
}
