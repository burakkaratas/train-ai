package com.reservation.reporting.adapter.out.owner;

import com.reservation.platform.client.ServiceClients;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/**
 * Sahibin günlük toplamlar uç noktası (ADR-0087): booking'de {@code /api/v1/bookings/daily-totals}, payment'ta
 * {@code /api/v1/payments/daily-totals}; yanıt ikisinde aynı biçimde. Adresler
 * {@code spring.http.serviceclient.booking.base-url} ve {@code spring.http.serviceclient.payment.base-url}. Gün ISO biçiminde
 * metin olarak gider ({@code 2026-12-23}): dönüştürücüye kalsaydı sunucunun yereline göre biçimlenebilirdi.
 */
interface OwnerTotalsClient {

    /** booking-service. */
    @HttpExchange("/api/v1/bookings")
    @ClientRegistrationId(ServiceClients.REGISTRATION_ID)
    interface Bookings {
        @GetExchange("/daily-totals")
        Totals dailyTotals(@RequestParam String day);
    }

    /** payment-service. */
    @HttpExchange("/api/v1/payments")
    @ClientRegistrationId(ServiceClients.REGISTRATION_ID)
    interface Payments {
        @GetExchange("/daily-totals")
        Totals dailyTotals(@RequestParam String day);
    }

    /** Sahibin {@code DailyTotalsResponse}'u. */
    record Totals(LocalDate day, List<Total> totals) {}

    record Total(String status, String currency, long count, BigDecimal amount) {}
}
