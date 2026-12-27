package com.reservation.inventory.adapter.out.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/**
 * Spring Data JPA deposu: gerçekleştirimini Spring uygulama açılırken üretir. {@code @Query} JPQL'dir: tablo ve sütun
 * değil, entity ve alan adları ({@code EventEntity}, {@code providerId}). Sorgular uygulama açılırken derlenir;
 * yanlış bir alan adı uygulamayı açtırmaz.
 *
 * <p>{@link Limit}: SQL'de {@code LIMIT ?}. Görünürlük koşulu {@code Event.isVisibleTo}'nun SQL karşılığıdır: taslak
 * yalnızca sahibine ve yöneticiye görünür.
 */
interface EventJpaRepository extends JpaRepository<EventEntity, UUID> {

    /**
     * Komutlar için okuma, satır kilidiyle (ADR-0028). PostgreSQL'de {@code select ... for no key update}: satırı
     * değiştirmek isteyen başka işlem bekler, okuyan beklemez. Kilit en çok 5 saniye beklenir (platformun
     * {@code jakarta.persistence.lock.timeout} varsayılanı), sonra {@code CannotAcquireLockException}.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from EventEntity e where e.id = :id")
    Optional<EventEntity> findForUpdate(UUID id);

    @Query("""
            select e from EventEntity e
            where e.status <> com.reservation.inventory.domain.EventStatus.DRAFT or e.providerId = :viewer or :admin = true
            order by e.id""")
    List<EventEntity> findVisible(UUID viewer, boolean admin, Limit limit);

    @Query("""
            select e from EventEntity e
            where e.id > :after
              and (e.status <> com.reservation.inventory.domain.EventStatus.DRAFT or e.providerId = :viewer or :admin = true)
            order by e.id""")
    List<EventEntity> findVisibleAfter(UUID after, UUID viewer, boolean admin, Limit limit);

    @Query("select e from EventEntity e where e.providerId = :owner order by e.id desc")
    List<EventEntity> findOwned(UUID owner, Limit limit);

    @Query("select e from EventEntity e where e.providerId = :owner and e.id < :before order by e.id desc")
    List<EventEntity> findOwnedBefore(UUID owner, UUID before, Limit limit);
}
