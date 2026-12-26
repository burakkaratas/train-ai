package com.reservation.booking.adapter.in.messaging;

import com.reservation.booking.application.port.in.ProviderCancellations;
import com.reservation.events.inventory.CatalogEntry;
import com.reservation.events.inventory.CatalogEvent;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code inventory.catalog}'un dinleyicisi (ADR-0094): sağlayıcının iptali. Etkinlik iptal edilince
 * ({@code EVENT_CANCELLED}) etkinliğin, kaynak kapatılınca ({@code RESOURCE_CLOSED}) kaynağın onaylı rezervasyonları
 * iptale girer; her biri kendi saga'sıyla geri alınır ve iade edilir. Kataloğun öbür olayları (tanım, yayın, erteleme)
 * booking'i ilgilendirmez.
 *
 * <p>Tekrar gelen olay zararsız: ikinci turda onaylı rezervasyon kalmamıştır. Veritabanı hatası fırlar; platformun hata
 * işleyicisi yeniden dener, denemeler biterse {@code inventory.catalog.DLT}'ye yazar.
 */
@Component
class CatalogEventListener {

    static final String TOPIC = "inventory.catalog";

    private static final Logger LOG = LoggerFactory.getLogger(CatalogEventListener.class);

    private final ProviderCancellations cancellations;

    CatalogEventListener(ProviderCancellations cancellations) {
        this.cancellations = cancellations;
    }

    @KafkaListener(topics = TOPIC)
    void on(CatalogEvent event) {
        switch (event.getType()) {
            case EVENT_CANCELLED -> {
                CatalogEntry entry = event.getEvent();
                if (entry == null) {
                    LOG.atWarn()
                            .addKeyValue("event.id", event.getEventId())
                            .log("Event cancellation without its event, skipped");
                    return;
                }
                log(event, cancellations.eventCancelled(UUID.fromString(entry.getEventId())));
            }
            case RESOURCE_CLOSED -> log(event, cancellations.resourceClosed(UUID.fromString(event.getResourceId())));
            case UNKNOWN, RESOURCE_DEFINED, EVENT_PUBLISHED, EVENT_RESCHEDULED -> {
                // booking'in işi değil.
            }
        }
    }

    private static void log(CatalogEvent event, int cancelling) {
        LOG.atInfo()
                .addKeyValue("event.action", "booking.provider.cancellation")
                .addKeyValue("event.id", event.getEventId())
                .addKeyValue("catalog.event.type", event.getType().name())
                .addKeyValue("resource.id", event.getResourceId())
                .addKeyValue("booking.cancelling", cancelling)
                .log("Provider cancellation, confirmed bookings are being cancelled");
    }
}
