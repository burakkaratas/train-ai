package com.reservation.payment;

import com.reservation.platform.test.AbstractSchemaIT;
import java.util.Map;

class SchemaIT extends AbstractSchemaIT {

    @Override
    protected Map<String, String> accepted() {
        return Map.of(
                "unique_indexes_with_nullable_columns payment_active_booking_key",
                "booking_id üyelik ücretinde boş (ADR-0104): o satırların tekilliğini payment_active_membership_key"
                        + " tutar. İndekse 'booking_id is not null' eklenemez: dağıtım sürerken eski podun"
                        + " 'on conflict (booking_id) where status in (...)' ifadesi indeksi bulamaz");
    }
}
