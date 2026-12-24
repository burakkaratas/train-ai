package com.reservation.backoffice.application.port.out;

import com.reservation.backoffice.application.EventDetail;
import java.util.UUID;

/**
 * Etkinliğin sahibi (inventory-service). Komutun yanıtı sahibin o anki durumudur: işlemden sonraki ekran okuma modelini
 * beklemez, yazdığını hemen görür (read-your-writes).
 */
public interface Events {

    EventDetail find(UUID id);

    /** Taslağı yayınlar; {@code version} ekrandaki sürüm, arada değiştiyse 409 (ADR-0028). */
    EventDetail publish(UUID id, long version);

    EventDetail cancel(UUID id, long version);
}
