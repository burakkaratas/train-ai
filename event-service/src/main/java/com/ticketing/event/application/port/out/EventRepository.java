package com.ticketing.event.application.port.out;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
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

    /** {@code after}'dan büyük kimlikli en fazla {@code limit} etkinlik, kimliğe göre artan sırada. */
    List<Event> findAfter(@Nullable EventId after, int limit);
}
