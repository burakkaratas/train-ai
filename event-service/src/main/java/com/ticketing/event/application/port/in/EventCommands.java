package com.ticketing.event.application.port.in;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import java.time.Instant;

/**
 * Giriş portu: etkinliği değiştiren use case'ler (komutlar).
 *
 * <p>Komutlar ve sorgular ayrı arayüzlerdedir (Command-Query Separation): bir adapter sadece okuyorsa
 * {@link EventQueries}'i tanır, değiştiremez.
 *
 * <p>GEÇİCİ: Bulunamayan kimlik için şimdilik {@code java.util.NoSuchElementException} atılır; step-01.17'de
 * {@code BusinessException}'a geçilecek.
 */
public interface EventCommands {

    Event create(CreateEventCommand command);

    Event publish(EventId id);

    Event reschedule(EventId id, Instant newStartsAt);

    Event cancel(EventId id);

    /** Yeni etkinlik için gereken bilgiler. Kimlik ve durum burada yok: onları uygulama belirler. */
    record CreateEventCommand(String name, String venue, Instant startsAt, int capacity) {}
}
