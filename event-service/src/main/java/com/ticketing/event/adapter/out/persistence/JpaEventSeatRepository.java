package com.ticketing.event.adapter.out.persistence;

import com.ticketing.event.application.port.out.EventSeatRepository;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventSeat;
import com.ticketing.event.domain.SectionCode;
import java.util.List;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link EventSeatRepository} portunun PostgreSQL gerçekleştirimi (ADR-0031). */
@Repository
class JpaEventSeatRepository implements EventSeatRepository {

    private final EventSeatJpaRepository entities;

    JpaEventSeatRepository(EventSeatJpaRepository entities) {
        this.entities = entities;
    }

    /** {@code MANDATORY}: koltuklar yayınlamayla aynı işlemde oluşur; biri olup öbürü olmayamaz. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int createFor(Event event) {
        return entities.createFor(event.id().value(), event.venueId().value());
    }

    @Override
    public List<EventSeat> findBySection(EventId event, SectionCode section) {
        return entities.findBySection(event.value(), section.value()).stream()
                .map(EventSeatEntity::toDomain)
                .toList();
    }
}
