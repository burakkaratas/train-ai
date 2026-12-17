package com.reservation.inventory.adapter.in.web;

import static com.reservation.inventory.adapter.in.web.EventControllerWebTest.customer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verifyNoInteractions;

import com.reservation.inventory.application.port.in.SeatHoldCommands;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Koltuk tutma API'sinin HTTP çevirisi (ADR-0032). Kurallar: {@code SeatHoldTest}, {@code SeatHoldServiceTest}. */
@WebMvcTest(SeatHoldController.class)
class SeatHoldControllerWebTest {

    /** {@code customer()} isteğinin kullanıcısı. */
    static final UUID CUSTOMER_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");

    static final EventId EVENT = new EventId(UUID.fromString("019b1c3e-0000-7000-8000-000000000010"));
    static final HoldId HOLD = new HoldId(UUID.fromString("019b1c3e-0000-7000-8000-000000000020"));
    static final SeatId SEAT_1 = new SeatId(UUID.fromString("019b1c3e-0000-7000-8000-000000000031"));
    static final SeatId SEAT_2 = new SeatId(UUID.fromString("019b1c3e-0000-7000-8000-000000000032"));
    static final Instant EXPIRES = Instant.parse("2026-12-14T10:10:00Z");

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    SeatHoldCommands commands;

    @Test
    void holdReturns201WithTheHoldAndItsAddress() {
        given(commands.hold(any(), any(), any()))
                .willReturn(new SeatHold(HOLD, EVENT, CUSTOMER_ID, List.of(SEAT_1, SEAT_2), EXPIRES));

        assertThat(mvc.post()
                        .with(customer())
                        .uri("/api/v1/events/{id}/holds", EVENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seatIds\":[\"%s\",\"%s\"]}".formatted(SEAT_1, SEAT_2)))
                .hasStatus(201)
                .hasHeader("Location", "http://localhost/api/v1/events/%s/holds/%s".formatted(EVENT, HOLD))
                .bodyJson()
                .isLenientlyEqualTo("""
                        {"id":"%s","eventId":"%s","seatIds":["%s","%s"],"expiresAt":"2026-12-14T10:10:00Z"}
                        """.formatted(HOLD, EVENT, SEAT_1, SEAT_2));
        then(commands).should().hold(EVENT, List.of(SEAT_1, SEAT_2), Requester.user(CUSTOMER_ID));
    }

    @Test
    void theSeatsMustBeGiven() {
        assertThat(mvc.post()
                        .with(customer())
                        .uri("/api/v1/events/{id}/holds", EVENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .hasStatus(400)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("PLT-VAL-0001");
        verifyNoInteractions(commands);
    }

    @Test
    void aTakenSeatIs409() {
        given(commands.hold(any(), any(), any()))
                .willThrow(new BusinessException(Reason.CONFLICT, "INV-BUS-0011", SEAT_1));

        assertThat(mvc.post()
                        .with(customer())
                        .uri("/api/v1/events/{id}/holds", EVENT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"seatIds\":[\"%s\"]}".formatted(SEAT_1)))
                .hasStatus(409)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-BUS-0011");
    }

    @Test
    void releaseReturns204() {
        assertThat(mvc.delete().with(customer()).uri("/api/v1/events/{id}/holds/{hold}", EVENT, HOLD))
                .hasStatus(204);
        then(commands).should().release(EVENT, HOLD, Requester.user(CUSTOMER_ID));
    }

    @Test
    void releasingSomeoneElsesHoldIs404() {
        willThrow(new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", HOLD.value()))
                .given(commands)
                .release(any(), any(), any());

        assertThat(mvc.delete().with(customer()).uri("/api/v1/events/{id}/holds/{hold}", EVENT, HOLD))
                .hasStatus(404)
                .bodyJson()
                .extractingPath("$.errorCode")
                .isEqualTo("INV-BUS-0012");
    }
}
