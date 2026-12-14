package com.ticketing.event.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ticketing.event.adapter.out.memory.InMemoryEventRepository;
import com.ticketing.event.application.port.in.EventCommands.CreateEventCommand;
import com.ticketing.event.application.port.in.EventQueries.EventPage;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.Test;

/**
 * Use case testi: gerçek servis + bellek içi depo (fake) + sabit saat. Mockito yok: davranışı test ediyoruz,
 * hangi metodun çağrıldığını değil. Hexagonal yapının faydası: çıkış portu kolayca bir sahtesiyle değiştirilir.
 */
class EventServiceTest {

    static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    final EventService service = new EventService(new InMemoryEventRepository(), Clock.fixed(NOW, ZoneOffset.UTC));

    Event create(String name) {
        return service.create(new CreateEventCommand(name, "Ankara", NOW.plus(Duration.ofDays(10)), 100));
    }

    @Test
    void createdEventIsStoredAsDraft() {
        Event created = create("Konser");

        assertThat(service.find(created.id())).hasValue(created);
        assertThat(created.status()).isEqualTo(EventStatus.DRAFT);
    }

    @Test
    void commandsAreApplied() {
        EventId id = create("Konser").id();

        service.publish(id);
        Event cancelled = service.cancel(id);

        assertThat(cancelled.status()).isEqualTo(EventStatus.CANCELLED);
        assertThat(service.find(id)).hasValue(cancelled);
    }

    @Test
    void unknownEventIsReported() {
        assertThatThrownBy(() -> service.publish(EventId.newId(0))).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void listIsPagedWithCursor() {
        for (int i = 1; i <= 5; i++) {
            create("Etkinlik " + i);
        }

        EventPage first = service.list(null, 2);
        EventPage second = service.list(first.next(), 2);
        EventPage last = service.list(second.next(), 2);

        assertThat(first.items()).hasSize(2);
        assertThat(second.items()).hasSize(2);
        assertThat(last.items()).hasSize(1);
        assertThat(last.next()).isNull();
        assertThat(first.items()).doesNotContainAnyElementsOf(second.items());
    }
}
