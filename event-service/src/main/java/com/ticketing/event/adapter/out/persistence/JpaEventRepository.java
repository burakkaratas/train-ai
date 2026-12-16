package com.ticketing.event.adapter.out.persistence;

import com.ticketing.event.application.port.out.EventRepository;
import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link EventRepository} portunun PostgreSQL gerçekleştirimi: domain ile entity arasında çevirir (ADR-0024). */
@Repository
class JpaEventRepository implements EventRepository {

    private final EventJpaRepository entities;

    JpaEventRepository(EventJpaRepository entities) {
        this.entities = entities;
    }

    @Override
    public void add(Event event) {
        // isNew() true: Spring Data persist çağırır, Hibernate işlem biterken tek bir INSERT yazar.
        entities.save(EventEntity.from(event));
    }

    /**
     * {@code MANDATORY}: çağıranın işlemi olmalı, yoksa hata. Burada {@code save} yok; değişiklik, entity yönetilen
     * durumdayken işlem biterken yazılır. İşlem dışında çağrılsaydı değişiklik sessizce kaybolurdu.
     *
     * <p>{@code getReferenceById} veritabanına gitmez: aynı işlemde {@code findById} ile okunan entity'yi Hibernate'in
     * birinci düzey önbelleğinden (persistence context) verir.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void update(Event event) {
        entities.getReferenceById(event.id().value()).apply(event);
    }

    @Override
    public Optional<Event> findById(EventId id) {
        return entities.findById(id.value()).map(EventEntity::toDomain);
    }

    @Override
    public List<Event> findAfter(@Nullable EventId after, int limit, Requester viewer) {
        List<EventEntity> found = after == null
                ? entities.findVisible(viewer.userId(), viewer.admin(), Limit.of(limit))
                : entities.findVisibleAfter(after.value(), viewer.userId(), viewer.admin(), Limit.of(limit));
        return found.stream().map(EventEntity::toDomain).toList();
    }
}
