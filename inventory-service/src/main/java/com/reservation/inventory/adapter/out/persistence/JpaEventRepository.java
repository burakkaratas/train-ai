package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Requester;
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
     * durumdayken yazılır (dirty checking). İşlem dışında çağrılsaydı değişiklik sessizce kaybolurdu.
     *
     * <p>{@code getReferenceById} veritabanına gitmez: aynı işlemde {@code findForUpdate} ile okunan entity'yi
     * Hibernate'in birinci düzey önbelleğinden (persistence context) verir.
     *
     * <p>{@code flush}: {@code UPDATE} işlem bitmeden, şimdi yazılır; Hibernate de entity'nin sürümünü şimdi artırır.
     * Yanıttaki {@code ETag} böylece veritabanındaki sürümdür (ADR-0028). Satır kilitli olduğu için erken yazmanın bir
     * bedeli yok; hiçbir alan değişmediyse {@code UPDATE} de yazılmaz, sürüm de artmaz.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Event update(Event event) {
        EventEntity entity = entities.getReferenceById(event.id().value());
        entity.apply(event);
        entities.flush();
        return entity.toDomain();
    }

    /**
     * Okumalar kendi salt-okunur işleminde (çağıranınki varsa ona katılır): fiyatlar tembel yüklenir, domain nesnesi
     * kurulurken oturum açık olmalı. İşlemsiz çağrıda oturum sorgudan hemen sonra kapanırdı
     * ({@code LazyInitializationException}).
     */
    @Override
    @Transactional(readOnly = true)
    public Optional<Event> findById(EventId id) {
        return entities.findById(id.value()).map(EventEntity::toDomain);
    }

    /** {@code MANDATORY}: kilit işlemle biter; işlemsiz bir kilit sorgunun sonunda bırakılır, hiçbir şeyi korumaz. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Event> findForUpdate(EventId id) {
        return entities.findForUpdate(id.value()).map(EventEntity::toDomain);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Event> findAfter(@Nullable EventId after, int limit, Requester viewer) {
        List<EventEntity> found = after == null
                ? entities.findVisible(viewer.userId(), viewer.admin(), Limit.of(limit))
                : entities.findVisibleAfter(after.value(), viewer.userId(), viewer.admin(), Limit.of(limit));
        return found.stream().map(EventEntity::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Event> findOwnedBefore(@Nullable EventId before, int limit, ProviderId owner) {
        List<EventEntity> found = before == null
                ? entities.findOwned(owner.value(), Limit.of(limit))
                : entities.findOwnedBefore(owner.value(), before.value(), Limit.of(limit));
        return found.stream().map(EventEntity::toDomain).toList();
    }
}
