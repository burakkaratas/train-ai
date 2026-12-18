package com.reservation.inventory.domain;

/**
 * Uygulama olayı (ADR-0043): etkinlik iptal edildi. {@code EventService.cancel} işlemin içinde yayınlar; dinleyici
 * işlem commit edildikten sonra çalışır. Yalnızca kimlik taşır: dinleyici gerekeni kendisi okur, olay bir anlık
 * görüntü değildir.
 *
 * @param eventId iptal edilen etkinlik
 */
public record EventCancelled(EventId eventId) {}
