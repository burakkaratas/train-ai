package com.reservation.inventory.adapter.in.web;

import static com.reservation.inventory.adapter.in.web.EventControllerWebTest.ORHAN_ID;
import static com.reservation.inventory.adapter.in.web.EventControllerWebTest.customer;
import static com.reservation.inventory.adapter.in.web.EventControllerWebTest.provider;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.verifyNoInteractions;

import com.reservation.inventory.application.port.in.VenueCommands;
import com.reservation.inventory.application.port.in.VenueCommands.DefineVenueCommand;
import com.reservation.inventory.application.port.in.VenueQueries;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.Venue;
import com.reservation.inventory.domain.VenueId;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Salon API'sinin HTTP çevirisi (ADR-0031). Kurallar domain'de: {@code VenueTest}. */
@WebMvcTest(VenueController.class)
class VenueControllerWebTest {

    static final VenueId ID = new VenueId(UUID.fromString("019b1c3e-0000-7000-8000-000000000001"));
    static final List<Section> SECTIONS =
            List.of(new Section(new SectionCode("A"), List.of(new SeatRow("1", 20), new SeatRow("2", 22))));
    static final Venue VENUE = new Venue(ID, new ProviderId(ORHAN_ID), "Ankara Arena", SECTIONS);
    static final String BODY = """
            {"name":"Ankara Arena","sections":[{"code":"A","rows":[{"label":"1","seats":20},{"label":"2","seats":22}]}]}
            """;

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    VenueCommands commands;

    @MockitoBean
    VenueQueries queries;

    @Test
    void defineReturns201WithTheSeatPlan() {
        given(commands.define(any(), any())).willReturn(VENUE);

        assertThat(mvc.post()
                        .with(provider())
                        .uri("/api/v1/venues")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .hasStatus(201)
                .hasHeader("Location", "http://localhost/api/v1/venues/" + ID)
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"name":"Ankara Arena","seats":42,
                         "sections":[{"code":"A","seats":42,"rows":[{"label":"1","seats":20},{"label":"2","seats":22}]}]}
                        """);
        then(commands).should().define(new DefineVenueCommand("Ankara Arena", SECTIONS), Requester.user(ORHAN_ID));
    }

    @Test
    void customerCannotDefineAVenue() {
        assertThat(mvc.post()
                        .with(customer())
                        .uri("/api/v1/venues")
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
                        .uri("/api/v1/venues")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Salon","sections":[{"code":"A","rows":[{"label":"1","seats":201}]}]}
                                """))
                .hasStatus(400)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-VAL-0010");
        verifyNoInteractions(commands);
    }

    @Test
    void unknownVenueIs404() {
        given(queries.get(ID)).willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0006", ID.value()));

        assertThat(mvc.get().with(customer()).uri("/api/v1/venues/{id}", ID))
                .hasStatus(404)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-BUS-0006");
    }
}
