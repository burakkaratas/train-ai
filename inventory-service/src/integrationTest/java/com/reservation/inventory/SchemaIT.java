package com.reservation.inventory;

import com.reservation.platform.test.AbstractSchemaIT;
import java.util.Map;

class SchemaIT extends AbstractSchemaIT {

    /**
     * {@code resource_occupancy}'de iki tür satır var (ADR-0036, ADR-0037): etkinlik satırında {@code hold_id}, aralık tutmasında
     * {@code event_id} boştur. Tekil kısıtlar dolu değerler için: bir etkinliğin tek doluluk satırı, bir tutmanın tek
     * satırı. Boş değerlerin birbirinden farklı sayılması istenen davranış.
     */
    @Override
    protected Map<String, String> accepted() {
        return Map.of(
                "unique_indexes_with_nullable_columns resource_occupancy_event_id_key",
                "tutma satırında event_id boş; etkinlik başına tek satır yalnızca etkinlik satırları için",
                "unique_indexes_with_nullable_columns resource_occupancy_hold_id_key",
                "etkinlik satırında hold_id boş; tutma başına tek satır yalnızca tutmalar için");
    }
}
