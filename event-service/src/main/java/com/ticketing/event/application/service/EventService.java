package com.ticketing.event.application.service;

import com.ticketing.event.application.port.in.EventCommands;
import com.ticketing.event.application.port.in.EventQueries;
import com.ticketing.event.application.port.out.EventRepository;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
import com.ticketing.platform.error.BusinessException;
import com.ticketing.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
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
    public Event create(CreateEventCommand command, Requester requester) {
        Instant now = clock.instant();
        Event event = Event.draft(
                EventId.newId(now.toEpochMilli()),
                requester.asOrganizer(),
                command.name(),
                command.venue(),
                command.startsAt(),
                command.capacity(),
                now);
        return events.save(event);
    }

    @Override
    public Event publish(EventId id, Requester requester) {
        return update(id, requester, event -> event.publish(requester));
    }

    @Override
    public Event reschedule(EventId id, Instant newStartsAt, Requester requester) {
        return update(id, requester, event -> event.reschedule(newStartsAt, clock.instant(), requester));
    }

    @Override
    public Event cancel(EventId id, Requester requester) {
        return update(id, requester, event -> event.cancel(requester));
    }

    @Override
    public Event get(EventId id, Requester requester) {
        return events.findById(id)
                .filter(event -> event.isVisibleTo(requester))
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "EVT-BUS-0001", id.value()));
    }

    @Override
    public EventPage list(@Nullable EventId after, int limit, Requester requester) {
        // Bir fazla oku: limit+1. eleman varsa sonraki sayfa da var demektir (ayrı bir COUNT sorgusu gerekmez).
        List<Event> found = events.findAfter(after, limit + 1, requester);
        if (found.size() <= limit) {
            return new EventPage(found, null);
        }
        List<Event> page = found.subList(0, limit);
        return new EventPage(List.copyOf(page), page.getLast().id());
    }

    /**
     * Göremediği etkinlik kullanıcı için yoktur (404); var olduğunu bile öğrenmez. Görebildiği ama yönetemediği
     * etkinlikte domain komutu reddeder (403).
     */
    private Event update(EventId id, Requester requester, UnaryOperator<Event> change) {
        return events.save(change.apply(get(id, requester)));
    }
}
