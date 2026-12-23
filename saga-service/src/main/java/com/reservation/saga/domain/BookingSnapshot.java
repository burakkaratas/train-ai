package com.reservation.saga.domain;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Ödeme isteği anındaki rezervasyon ({@code PAYMENT_REQUESTED}'dan): saga'nın komutları için gereken her şey. Saga
 * booking'e sormaz; görüntü saga'nın satırında kalır.
 *
 * @param requestKey ödeme isteğinin anahtarı (UUID v3, ADR-0074): payment aynı anahtarla ikinci ödemeyi açmaz
 */
public record BookingSnapshot(
        UUID bookingId,
        UUID customerId,
        UUID providerId,
        BigDecimal amount,
        String currency,
        String method,
        String requestKey,
        Allocation allocation) {}
