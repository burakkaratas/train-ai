package com.ticketing.event.application.port.in;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Giriş portu: etkinliği değiştirmeyen use case'ler (sorgular). */
public interface EventQueries {

    Optional<Event> find(EventId id);

    /**
     * Cursor (keyset) sayfalama: {@code after} kimliğinden sonraki en fazla {@code limit} etkinlik, kimlik sırasıyla.
     * UUID v7 zamanla arttığı için kimlik sırası, oluşturulma sırasıdır.
     *
     * @param after önceki sayfanın {@link EventPage#next()} değeri; ilk sayfa için {@code null}
     */
    EventPage list(@Nullable EventId after, int limit);

    /**
     * Bir sayfa etkinlik.
     *
     * @param next sonraki sayfa için cursor; son sayfada {@code null}
     */
    record EventPage(List<Event> items, @Nullable EventId next) {}
}
