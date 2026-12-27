package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@link ResourceRepository} portunun PostgreSQL gerçekleştirimi. */
@Repository
class JpaResourceRepository implements ResourceRepository {

    private final ResourceJpaRepository entities;
    private final JdbcClient jdbc;

    JpaResourceRepository(ResourceJpaRepository entities, JdbcClient jdbc) {
        this.entities = entities;
        this.jdbc = jdbc;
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

    @Override
    @Transactional(readOnly = true)
    public List<Resource> findOpenAfter(@Nullable ResourceId after, int limit, boolean rentableOnly) {
        List<ResourceEntity> found = after == null
                ? entities.findOpen(rentableOnly, Limit.of(limit))
                : entities.findOpenAfter(after.value(), rentableOnly, Limit.of(limit));
        return found.stream().map(ResourceEntity::toDomain).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Resource> findOwnedBefore(
            @Nullable ResourceId before, int limit, boolean rentableOnly, ProviderId owner) {
        List<ResourceEntity> found = before == null
                ? entities.findOwned(owner.value(), rentableOnly, Limit.of(limit))
                : entities.findOwnedBefore(owner.value(), before.value(), rentableOnly, Limit.of(limit));
        return found.stream().map(ResourceEntity::toDomain).toList();
    }

    /**
     * Kaynağın tek değişen sütunu düz SQL ile (ADR-0094): entity {@code @Immutable} kalır. Yalnızca açık kaynak kapanır;
     * aynı anda gelen ikinci kapatma 0 satır görür.
     */
    @Override
    public boolean close(Resource closed) {
        Instant closedAt = closed.closedAt();
        if (closedAt == null) {
            return false;
        }
        return jdbc.sql("update resource set closed_at = :closedAt where id = :id and closed_at is null")
                        .param("closedAt", closedAt.atOffset(ZoneOffset.UTC))
                        .param("id", closed.id().value())
                        .update()
                == 1;
    }
}
