package com.ticketing.event.adapter.out.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/**
 * Spring Data JPA deposu: gerçekleştirimini Spring uygulama açılırken üretir. {@code @Query} JPQL'dir: tablo ve sütun
 * değil, entity ve alan adları ({@code EventEntity}, {@code organizerId}). Sorgular uygulama açılırken derlenir;
 * yanlış bir alan adı uygulamayı açtırmaz.
 *
 * <p>{@link Limit}: SQL'de {@code LIMIT ?}. Görünürlük koşulu {@code Event.isVisibleTo}'nun SQL karşılığıdır: taslak
 * yalnızca sahibine ve yöneticiye görünür.
 */
interface EventJpaRepository extends JpaRepository<EventEntity, UUID> {

    @Query("""
            select e from EventEntity e
            where e.status <> com.ticketing.event.domain.EventStatus.DRAFT or e.organizerId = :viewer or :admin = true
            order by e.id""")
    List<EventEntity> findVisible(UUID viewer, boolean admin, Limit limit);

    @Query("""
            select e from EventEntity e
            where e.id > :after
              and (e.status <> com.ticketing.event.domain.EventStatus.DRAFT or e.organizerId = :viewer or :admin = true)
            order by e.id""")
    List<EventEntity> findVisibleAfter(UUID after, UUID viewer, boolean admin, Limit limit);
}
