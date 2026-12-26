package com.reservation.saga.domain;

import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * İstek anındaki rezervasyon ({@code PAYMENT_REQUESTED} ya da {@code CANCEL_REQUESTED} olayından): saga'nın komutları
 * için gereken her şey. Saga booking'e sormaz; görüntü saga'nın satırında kalır.
 *
 * @param method ödeme yöntemi; yalnızca ödeme saga'sında. İptal saga'sı parayı almaz, yöntemi yoktur (ADR-0094)
 * @param requestKey isteğin anahtarı: ödemede payment'ın tekrarlanabilirlik anahtarı (UUID v3, ADR-0074), iptalde
 *     rezervasyonun kimliği ve sürümü ({@code cancel:<booking>:<version>}). Aynı anahtarla ikinci saga açılmaz
 */
public record BookingSnapshot(
        UUID bookingId,
        UUID customerId,
        UUID providerId,
        BigDecimal amount,
        String currency,
        @Nullable String method,
        String requestKey,
        Allocation allocation) {}
