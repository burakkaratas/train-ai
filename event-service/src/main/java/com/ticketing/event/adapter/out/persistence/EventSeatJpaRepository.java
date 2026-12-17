package com.ticketing.event.adapter.out.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Spring Data JPA deposu: etkinlik koltukları. */
interface EventSeatJpaRepository extends JpaRepository<EventSeatEntity, UUID> {

    /**
     * Etkinliğin koltukları, salonun sıralarından: her sıra {@code generate_series(1, seats)} ile numaralara açılır.
     * 20.000 koltuk tek bir SQL cümlesi; Java'da 20.000 nesne kurulmaz, ağdan 20.000 satır gitmez. Kimlikleri veritabanı
     * üretir ({@code uuidv7()}). JPQL'de {@code generate_series} olmadığı için yerel SQL.
     */
    @Modifying
    @Query(nativeQuery = true, value = """
                    insert into event_seat (event_id, section, row_position, row_label, number)
                    select :event, r.section, r.position, r.label, n
                    from venue_row r
                    cross join generate_series(1, r.seats) as n
                    where r.venue_id = :venue""")
    int createFor(UUID event, UUID venue);

    @Query("""
            select s from EventSeatEntity s
            where s.eventId = :event and s.section = :section
            order by s.rowPosition, s.number""")
    List<EventSeatEntity> findBySection(UUID event, String section);
}
