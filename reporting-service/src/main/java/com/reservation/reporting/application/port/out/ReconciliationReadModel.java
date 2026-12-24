package com.reservation.reporting.application.port.out;

import com.reservation.reporting.domain.DailyTotal;
import com.reservation.reporting.domain.ReportScope;
import java.time.LocalDate;
import java.util.List;

/**
 * Okuma modelinin aynı tanımla günlük toplamları (ADR-0087): sahibin uç noktasıyla aynı gün sınırı ve aynı durum adları.
 * Kapsam ilk argüman, okuma modelinin her okuyucusu gibi (ADR-0081); mutabakat bütün sağlayıcıları sayar
 * ({@link ReportScope.Everyone}).
 */
public interface ReconciliationReadModel {

    /** {@code booking_current}: günün açılan rezervasyonları (açılış anı kimlikten), son durum başına. */
    List<DailyTotal> bookings(ReportScope scope, LocalDate day);

    /** {@code fact_payment}: son sürümü günde olan ödemeler, son sonuç başına. */
    List<DailyTotal> payments(ReportScope scope, LocalDate day);
}
