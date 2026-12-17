package com.reservation.inventory.adapter.out.persistence;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Spring Data JPA deposu: etkinlik koltukları. */
interface EventSeatJpaRepository extends JpaRepository<EventSeatEntity, UUID> {

    /**
     * Etkinliğin koltukları, kaynağın sıralarından: her sıra {@code generate_series(1, seats)} ile numaralara açılır.
     * 20.000 koltuk tek bir SQL cümlesi; Java'da 20.000 nesne kurulmaz, ağdan 20.000 satır gitmez. Kimlikleri veritabanı
     * üretir ({@code uuidv7()}). JPQL'de {@code generate_series} olmadığı için yerel SQL.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
                    insert into event_seat (event_id, section, row_position, row_label, number)
                    select :event, r.section, r.position, r.label, n
                    from resource_row r
                    cross join generate_series(1, r.seats) as n
                    where r.resource_id = :resource""")
    int createFor(UUID event, UUID resource);

    @Query("""
            select s from EventSeatEntity s
            where s.eventId = :event and s.section = :section
            order by s.rowPosition, s.number""")
    List<EventSeatEntity> findBySection(UUID event, String section);

    @Query("select s from EventSeatEntity s where s.eventId = :event and s.id in :seats")
    List<EventSeatEntity> findByIds(UUID event, Collection<UUID> seats);

    /**
     * Redis kapalıyken tutma (ADR-0032). Koşul {@code WHERE}'de: boş, tutulmamış ya da tutması dolmuş koltuklar. Aynı
     * koltuğa aynı anda iki {@code UPDATE} gelirse ikincisi satır kilidinde bekler; ilki bitince satırın yeni hâline
     * bakar, koşul artık tutmaz, satırı yazmaz (READ COMMITTED). Yazılan satır sayısı koltuk sayısından azsa biri
     * araya girmiştir.
     *
     * <p>Yerel SQL: {@code @Immutable} bir entity'ye JPQL toplu güncellemesi Hibernate'te reddedilir.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
                    update event_seat
                    set hold_id = :hold, hold_owner = :owner, held_until = :until
                    where event_id = :event and id in (:seats)
                      and status = 'AVAILABLE'
                      and (held_until is null or held_until <= :now)""")
    int hold(UUID event, Collection<UUID> seats, UUID hold, UUID owner, Instant until, Instant now);

    @Query("""
            select s from EventSeatEntity s
            where s.eventId = :event and s.holdId = :hold and s.heldUntil > :now
            order by s.rowPosition, s.number""")
    List<EventSeatEntity> findHeld(UUID event, UUID hold, Instant now);

    @Modifying
    @Query(nativeQuery = true, value = """
                    update event_seat
                    set hold_id = null, hold_owner = null, held_until = null
                    where event_id = :event and hold_id = :hold""")
    int release(UUID event, UUID hold);
}
