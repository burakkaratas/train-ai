package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.Resource;
import java.time.Instant;

/**
 * Çıkış portu: kataloğun değişikliği (ADR-0083). Okuma modeli kapasiteyi, etkinliğin kaynağını ve durumunu bundan
 * bilir. Olay değişikliğin işleminde yazılır (outbox, ADR-0075): değişiklik commit edilirse olay da gider.
 */
public interface CatalogEvents {

    /** Kaynak tanımlandı; kaynak sonra değişmez. */
    void resourceDefined(Resource resource, Instant occurredAt);

    /**
     * Kaynak kapatıldı (ADR-0094): booking kaynağın onaylı aralık rezervasyonlarını iptale sokar. Okuma modeli yok sayar
     * (kapasite değişmez).
     */
    void resourceClosed(Resource resource, Instant occurredAt);

    /**
     * Etkinliğin durumu ya da saati değişti.
     *
     * @param event değişiklikten sonraki hali (yeni sürümüyle)
     */
    void eventChanged(Event event, EventChange change, Instant occurredAt);

    /** Etkinliğin değişikliği. Taslak olay yazmaz: okuma modeli yalnızca yayınlanmış etkinliği sayar. */
    enum EventChange {
        PUBLISHED,
        RESCHEDULED,
        CANCELLED
    }
}
