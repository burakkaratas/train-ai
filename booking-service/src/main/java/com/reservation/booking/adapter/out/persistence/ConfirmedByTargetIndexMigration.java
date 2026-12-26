package com.reservation.booking.adapter.out.persistence;

import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Göç V12 (ADR-0094): sağlayıcının iptalinin kısmi indeksleri, yazmayı kilitlemeden
 * ({@link ConcurrentPartitionIndexMigration}). Etkinlik iptal edilince etkinliğin, kaynak kapatılınca kaynağın onaylı
 * rezervasyonları sayfa sayfa okunur ({@link JdbcBookingRepository#FIND_CONFIRMED_BY_EVENT},
 * {@link JdbcBookingRepository#FIND_CONFIRMED_BY_RESOURCE}). İndeksler yalnızca onaylı rezervasyonları tutar; iptal
 * edilenler çıkar. Hedef sütun türe göre boş (slot ve adette {@code resource_id}, aralıkta {@code event_id}): yüklem
 * boşları da dışarıda bırakır; {@code event_id = $1} boş olmamayı zaten ima ettiğinden plan değişmez, şema denetimi
 * ({@code indexes_with_null_values}) geçer.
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
                        new Index(
                                EVENT_INDEX,
                                "_event_id_idx",
                                "(event_id) where status = 'CONFIRMED' and event_id is not null"),
                        new Index(
                                RESOURCE_INDEX,
                                "_resource_id_idx",
                                "(resource_id) where status = 'CONFIRMED' and resource_id is not null")));
    }
}
