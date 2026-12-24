package com.reservation.inventory.application.service;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventStatus;
import java.time.Instant;

/**
 * Etkinliğin denetim kaydındaki hâli (ADR-0088): sağlayıcının komutlarının değiştirdiği alanlar. Fiyatlar ve kaynak
 * oluşturmada belli olur, sonra değişmez; kayıtta yer tutmaz.
 */
record EventAudit(String name, EventStatus status, Instant startsAt, Instant endsAt, long version) {

    static EventAudit of(Event event) {
        return new EventAudit(event.name(), event.status(), event.startsAt(), event.endsAt(), event.version());
    }
}
