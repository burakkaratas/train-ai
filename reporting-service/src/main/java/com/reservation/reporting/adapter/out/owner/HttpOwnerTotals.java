package com.reservation.reporting.adapter.out.owner;

import com.reservation.reporting.application.port.out.OwnerTotals;
import com.reservation.reporting.domain.DailyTotal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * {@link OwnerTotals} portunun gerçekleştirimi (ADR-0087). Sahibin hatası ({@code ApiCallException}: ulaşılamadı, 5xx,
 * devre açık) çevrilmez: mutabakat o kaynağı "ulaşılamadı" sayar.
 */
@Component
@ImportHttpServices(group = "booking", types = OwnerTotalsClient.Bookings.class)
@ImportHttpServices(group = "payment", types = OwnerTotalsClient.Payments.class)
class HttpOwnerTotals implements OwnerTotals {

    private final OwnerTotalsClient.Bookings bookings;
    private final OwnerTotalsClient.Payments payments;

    HttpOwnerTotals(OwnerTotalsClient.Bookings bookings, OwnerTotalsClient.Payments payments) {
        this.bookings = bookings;
        this.payments = payments;
    }

    @Override
    public List<DailyTotal> bookings(LocalDate day) {
        return totals(bookings.dailyTotals(day.toString()));
    }

    @Override
    public List<DailyTotal> payments(LocalDate day) {
        return totals(payments.dailyTotals(day.toString()));
    }

    private static List<DailyTotal> totals(OwnerTotalsClient.Totals response) {
        return response.totals().stream()
                .map(total -> new DailyTotal(total.status(), total.currency(), total.count(), total.amount()))
                .toList();
    }
}
