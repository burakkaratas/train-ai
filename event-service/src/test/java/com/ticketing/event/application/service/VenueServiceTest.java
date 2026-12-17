package com.ticketing.event.application.service;

import static com.ticketing.event.application.service.EventServiceTest.NOW;
import static com.ticketing.event.application.service.EventServiceTest.ORHAN;
import static com.ticketing.event.application.service.EventServiceTest.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import com.ticketing.event.application.port.in.VenueCommands.DefineVenueCommand;
import com.ticketing.event.domain.SeatRow;
import com.ticketing.event.domain.Section;
import com.ticketing.event.domain.SectionCode;
import com.ticketing.event.domain.Venue;
import com.ticketing.event.domain.VenueId;
import com.ticketing.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Salon use case'leri: tanımla ve oku (ADR-0031). */
class VenueServiceTest {

    private final VenueService service =
            new VenueService(new InMemoryVenueRepository(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aDefinedVenueIsStoredAndOwnedByItsCreator() {
        Venue defined = service.define(
                new DefineVenueCommand(
                        "Salon", List.of(new Section(new SectionCode("A"), List.of(new SeatRow("1", 10))))),
                ORHAN);

        assertThat(service.get(defined.id())).isEqualTo(defined);
        assertThat(defined.ownerId()).isEqualTo(ORHAN.asOrganizer());
        assertThat(defined.id().value().version()).isEqualTo(7);
    }

    @Test
    void anUnknownVenueIsNotFound() {
        assertRejected(() -> service.get(new VenueId(UUID.randomUUID())), Reason.NOT_FOUND, "EVT-BUS-0006");
    }
}
