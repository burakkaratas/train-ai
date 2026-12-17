package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@link ResourceRepository} portunun PostgreSQL gerçekleştirimi. */
@Repository
class JpaResourceRepository implements ResourceRepository {

    private final ResourceJpaRepository entities;

    JpaResourceRepository(ResourceJpaRepository entities) {
        this.entities = entities;
    }

    /** Kaynak satırı ve sıraları: bir {@code INSERT} kaynağa, sıra başına bir {@code INSERT} {@code resource_row}'a. */
    @Override
    public void add(Resource resource) {
        entities.save(ResourceEntity.from(resource));
    }

    /** Kendi salt-okunur işleminde: sıralar tembel yüklenir, domain nesnesi oturum açıkken kurulur. */
    @Override
    @Transactional(readOnly = true)
    public Optional<Resource> findById(ResourceId id) {
        return entities.findById(id.value()).map(ResourceEntity::toDomain);
    }
}
