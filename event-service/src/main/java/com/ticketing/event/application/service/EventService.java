package com.ticketing.event.application.service;

import com.ticketing.event.application.port.in.EventCommands;
import com.ticketing.event.application.port.in.EventQueries;
import com.ticketing.event.application.port.out.EventRepository;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Etkinlik use case'leri. Giriş portlarını uygular, çıkış portunu ({@link EventRepository}) kullanır.
 *
 * <p>Saat bir {@link Clock} olarak enjekte edilir: testlerde {@code Clock.fixed(...)} ile zaman sabitlenir.
 */
@Service
class EventService implements EventCommands, EventQueries {

    private final EventRepository events;
    private final Clock clock;

    EventService(EventRepository events, Clock clock) {
        this.events = events;
        this.clock = clock;
    }

    @Override
    public Event create(CreateEventCommand command) {
        Instant now = clock.instant();
        Event event = Event.draft(
                EventId.newId(now.toEpochMilli()),
                command.name(),
                command.venue(),
                command.startsAt(),
                command.capacity(),
                now);
        return events.save(event);
    }

    @Override
    public Event publish(EventId id) {
        return update(id, Event::publish);
    }

    @Override
    public Event reschedule(EventId id, Instant newStartsAt) {
        return update(id, event -> event.reschedule(newStartsAt, clock.instant()));
    }

    @Override
    public Event cancel(EventId id) {
        return update(id, Event::cancel);
    }

    @Override
    public Optional<Event> find(EventId id) {
        return events.findById(id);
    }

    @Override
    public EventPage list(@Nullable EventId after, int limit) {
        // Bir fazla oku: limit+1. eleman varsa sonraki sayfa da var demektir (ayrı bir COUNT sorgusu gerekmez).
        List<Event> found = events.findAfter(after, limit + 1);
        if (found.size() <= limit) {
            return new EventPage(found, null);
        }
        List<Event> page = found.subList(0, limit);
        return new EventPage(List.copyOf(page), page.getLast().id());
    }

    private Event update(EventId id, UnaryOperator<Event> change) {
        Event current = events.findById(id).orElseThrow(() -> new NoSuchElementException("Etkinlik bulunamadı: " + id));
        return events.save(change.apply(current));
    }
}
