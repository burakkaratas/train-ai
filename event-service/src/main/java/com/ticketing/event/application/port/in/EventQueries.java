package com.ticketing.event.application.port.in;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Giriş portu: etkinliği değiştirmeyen use case'ler (sorgular). */
public interface EventQueries {

    /**
     * Kullanıcının görebildiği etkinlik. Yoksa ya da başkasının taslağıysa {@code BusinessException(NOT_FOUND,
     * "EVT-BUS-0001")}: ikisi ayırt edilmez, taslağın varlığı sızmaz (ADR-0014).
     */
    Event get(EventId id, Requester requester);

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
