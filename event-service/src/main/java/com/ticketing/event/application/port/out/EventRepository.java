package com.ticketing.event.application.port.out;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Çıkış portu: etkinliklerin saklanması. Uygulama sadece bu arayüzü bilir; gerçekleştirimi giden bir adapter'dadır.
 * Şimdilik bellekte ({@code adapter.out.memory}), step-02'de PostgreSQL (JPA).
 */
public interface EventRepository {

    Event save(Event event);

    Optional<Event> findById(EventId id);

    /**
     * {@code after}'dan büyük kimlikli, {@code viewer}'ın görebildiği en fazla {@code limit} etkinlik, kimliğe göre artan
     * sırada. Görünürlük filtresi depoda uygulanır, sayfalamadan önce: aksi hâlde başkasının taslakları sayfayı
     * boşaltırdı. step-02'de SQL'e çevrilir: {@code WHERE id > :after AND (status <> 'DRAFT' OR organizer_id = :me)}.
     */
    List<Event> findAfter(@Nullable EventId after, int limit, Requester viewer);
}
