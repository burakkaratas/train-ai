package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.VenueRepository;
import com.reservation.inventory.domain.Venue;
import com.reservation.inventory.domain.VenueId;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@link VenueRepository} portunun PostgreSQL gerçekleştirimi. */
@Repository
class JpaVenueRepository implements VenueRepository {

    private final VenueJpaRepository entities;

    JpaVenueRepository(VenueJpaRepository entities) {
        this.entities = entities;
    }

    /** Salon satırı ve sıraları: bir {@code INSERT} salona, sıra başına bir {@code INSERT} {@code venue_row}'a. */
    @Override
    public void add(Venue venue) {
        entities.save(VenueEntity.from(venue));
    }

    /** Kendi salt-okunur işleminde: sıralar tembel yüklenir, domain nesnesi oturum açıkken kurulur. */
    @Override
    @Transactional(readOnly = true)
    public Optional<Venue> findById(VenueId id) {
        return entities.findById(id.value()).map(VenueEntity::toDomain);
    }
}
