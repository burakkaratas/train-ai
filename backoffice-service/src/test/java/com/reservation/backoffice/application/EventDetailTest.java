package com.reservation.backoffice.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EventDetailTest {

    @ParameterizedTest(name = "{0}: yayınlanır {1}, iptal edilir {2}")
    @CsvSource({"DRAFT, true, true", "PUBLISHED, false, true", "CANCELLED, false, false"})
    void theButtonsFollowTheStatus(String status, boolean publishable, boolean cancellable) {
        var event = new EventDetail(
                UUID.randomUUID(), UUID.randomUUID(), "Konser", Instant.EPOCH, Instant.EPOCH, status, 1);

        assertThat(event.publishable()).isEqualTo(publishable);
        assertThat(event.cancellable()).isEqualTo(cancellable);
    }
}
