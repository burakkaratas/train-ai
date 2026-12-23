package com.reservation.inventory.application.service;

import static com.reservation.inventory.application.service.EventServiceTest.NOW;
import static com.reservation.inventory.application.service.EventServiceTest.ORHAN;
import static com.reservation.inventory.application.service.EventServiceTest.assertRejected;
import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Kaynak use case'leri: tanımla ve oku (ADR-0031). */
class ResourceServiceTest {

    private final RecordingCatalogEvents catalog = new RecordingCatalogEvents();
    private final ResourceService service = new ResourceService(
            new InMemoryResourceRepository(),
            new InMemoryResourceOccupancy(new InMemoryEventRepository()),
            catalog,
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aDefinedResourceIsStoredAndOwnedByItsCreator() {
        Resource defined = service.define(
                new DefineResourceCommand(
                        "Kaynak",
                        List.of(new Section(new SectionCode("A"), List.of(new SlotRow("1", 10)))),
                        Duration.ofMinutes(45),
                        null),
                ORHAN);

        assertThat(service.get(defined.id())).isEqualTo(defined);
        assertThat(defined.ownerId()).isEqualTo(ORHAN.asProvider());
        assertThat(defined.id().value().version()).isEqualTo(7);
        assertThat(defined.turnover()).isEqualTo(Duration.ofMinutes(45));
        assertThat(catalog.calls).containsExactly("DEFINED " + defined.id().value());
    }

    @Test
    void anUnknownResourceIsNotFound() {
        assertRejected(() -> service.get(new ResourceId(UUID.randomUUID())), Reason.NOT_FOUND, "INV-BUS-0006");
    }
}
