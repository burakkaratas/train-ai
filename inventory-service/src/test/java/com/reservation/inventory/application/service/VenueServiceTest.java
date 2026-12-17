package com.reservation.inventory.application.service;

import static com.reservation.inventory.application.service.EventServiceTest.NOW;
import static com.reservation.inventory.application.service.EventServiceTest.ORHAN;
import static com.reservation.inventory.application.service.EventServiceTest.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.in.VenueCommands.DefineVenueCommand;
import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.Venue;
import com.reservation.inventory.domain.VenueId;
import com.reservation.platform.error.BusinessException.Reason;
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
        assertThat(defined.ownerId()).isEqualTo(ORHAN.asProvider());
        assertThat(defined.id().value().version()).isEqualTo(7);
    }

    @Test
    void anUnknownVenueIsNotFound() {
        assertRejected(() -> service.get(new VenueId(UUID.randomUUID())), Reason.NOT_FOUND, "INV-BUS-0006");
    }
}
