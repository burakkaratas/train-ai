package com.ticketing.event.application.port.in;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
import java.time.Instant;

/**
 * Giriş portu: etkinliği değiştiren use case'ler (komutlar).
 *
 * <p>Komutlar ve sorgular ayrı arayüzlerdedir (Command-Query Separation): bir adapter sadece okuyorsa
 * {@link EventQueries}'i tanır, değiştiremez.
 *
 * <p>Bulunamayan ya da kullanıcının göremediği kimlik: {@code BusinessException(NOT_FOUND, "EVT-BUS-0001")} (404).
 *
 * <p>Sahiplik (ADR-0014): Kullanıcının göremediği bir etkinlik (başkasının taslağı) bulunamamış gibi davranır (404).
 * Görebildiği ama yönetemediği bir etkinlikte domain {@code BusinessException(ACCESS_DENIED)} atar (403).
 */
public interface EventCommands {

    /** Etkinliğin sahibi, isteği yapan kullanıcı olur. */
    Event create(CreateEventCommand command, Requester requester);

    Event publish(EventId id, Requester requester);

    Event reschedule(EventId id, Instant newStartsAt, Requester requester);

    Event cancel(EventId id, Requester requester);

    /** Yeni etkinlik için gereken bilgiler. Kimlik ve durum burada yok: onları uygulama belirler. */
    record CreateEventCommand(String name, String venue, Instant startsAt, int capacity) {}
}
