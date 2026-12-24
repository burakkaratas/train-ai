package com.reservation.reporting.application.port.out;

import com.reservation.reporting.domain.DailyTotal;
import java.time.LocalDate;
import java.util.List;

/**
 * Sahip servislerin günlük toplamları (ADR-0087): booking ve payment'ın {@code SERVICE} rolüyle korunan uç noktaları.
 * Sahiplik kuralı çiğnenmez: okuma modeli sahibin tablosunu okumaz, sahibin kendisi sayar. Sahibe ulaşılamazsa
 * {@code ApiCallException}.
 */
public interface OwnerTotals {

    /** Günün (UTC) açılan rezervasyonları, son durum başına. */
    List<DailyTotal> bookings(LocalDate day);

    /** Son değişikliği günde olan sonuçlanmış ödemeler, son durum başına. */
    List<DailyTotal> payments(LocalDate day);
}
