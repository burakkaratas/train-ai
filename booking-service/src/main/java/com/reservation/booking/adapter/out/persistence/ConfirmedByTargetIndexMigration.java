package com.reservation.booking.adapter.out.persistence;

import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Göç V12 (ADR-0094): sağlayıcının iptalinin kısmi indeksleri, yazmayı kilitlemeden
 * ({@link ConcurrentPartitionIndexMigration}). Etkinlik iptal edilince etkinliğin, kaynak kapatılınca kaynağın onaylı
 * rezervasyonları sayfa sayfa okunur ({@link JdbcBookingRepository#FIND_CONFIRMED_BY_EVENT},
 * {@link JdbcBookingRepository#FIND_CONFIRMED_BY_RESOURCE}). İndeksler yalnızca onaylı rezervasyonları tutar; iptal
 * edilenler çıkar.
 */
@Component
public final class ConfirmedByTargetIndexMigration extends ConcurrentPartitionIndexMigration {

    static final String EVENT_INDEX = "booking_confirmed_event_idx";
    static final String RESOURCE_INDEX = "booking_confirmed_resource_idx";

    ConfirmedByTargetIndexMigration() {
        super(
                "12",
                "booking confirmed by event and resource",
                List.of(
                        new Index(EVENT_INDEX, "_event_id_idx", "(event_id) where status = 'CONFIRMED'"),
                        new Index(RESOURCE_INDEX, "_resource_id_idx", "(resource_id) where status = 'CONFIRMED'")));
    }
}
