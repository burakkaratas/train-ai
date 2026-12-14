package com.ticketing.event.application.port.in;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Giriş portu: etkinliği değiştirmeyen use case'ler (sorgular). */
public interface EventQueries {

    /** Kullanıcının görebildiği etkinlik; başkasının taslağı için boş (ADR-0014). */
    Optional<Event> find(EventId id, Requester requester);

    /**
     * Cursor (keyset) sayfalama: {@code after} kimliğinden sonraki en fazla {@code limit} etkinlik, kimlik sırasıyla.
     * UUID v7 zamanla arttığı için kimlik sırası, oluşturulma sırasıdır.
     *
     * Sadece kullanıcının görebildiği etkinlikler sayılır: başkasının taslağı sayfada yer kaplamaz.
     *
     * @param after önceki sayfanın {@link EventPage#next()} değeri; ilk sayfa için {@code null}
     */
    EventPage list(@Nullable EventId after, int limit, Requester requester);

    /**
     * Bir sayfa etkinlik.
     *
     * @param next sonraki sayfa için cursor; son sayfada {@code null}
     */
    record EventPage(List<Event> items, @Nullable EventId next) {}
}
