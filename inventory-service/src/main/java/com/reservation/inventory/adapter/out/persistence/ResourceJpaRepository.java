package com.reservation.inventory.adapter.out.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Spring Data JPA deposu: kaynaklar. */
interface ResourceJpaRepository extends JpaRepository<ResourceEntity, UUID> {

    // Gömülü kiralama koşulu: beş sütun birlikte dolu ya da boş (resource_rental_terms kısıtı); biri yeter.
    @Query("""
            select r from ResourceEntity r
            where r.closedAt is null and (:rentableOnly = false or r.rental.hourlyAmount is not null)
            order by r.id""")
    List<ResourceEntity> findOpen(boolean rentableOnly, Limit limit);

    @Query("""
            select r from ResourceEntity r
            where r.id > :after and r.closedAt is null and (:rentableOnly = false or r.rental.hourlyAmount is not null)
            order by r.id""")
    List<ResourceEntity> findOpenAfter(UUID after, boolean rentableOnly, Limit limit);

    @Query("""
            select r from ResourceEntity r
            where r.ownerId = :owner and (:rentableOnly = false or r.rental.hourlyAmount is not null)
            order by r.id desc""")
    List<ResourceEntity> findOwned(UUID owner, boolean rentableOnly, Limit limit);

    @Query("""
            select r from ResourceEntity r
            where r.ownerId = :owner and r.id < :before and (:rentableOnly = false or r.rental.hourlyAmount is not null)
            order by r.id desc""")
    List<ResourceEntity> findOwnedBefore(UUID owner, UUID before, boolean rentableOnly, Limit limit);
}
