package com.reservation.booking.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Bir rezervasyon (ADR-0046): müşterinin inventory'deki bir tutmasına bağlı, ödeme bekleyen kayıt. Bir tutmanın en çok
 * bir rezervasyonu olur; tekrarlanan istek aynı rezervasyonu bulur.
 *
 * @param customerId rezervasyonu yapan ve tutmayı yapan kullanıcı (token'daki {@code sub})
 * @param price inventory'nin teklifindeki fiyat; satış da aynı fiyatı yazar
 * @param expiresAt tutmanın bitişi; ödeme bu ana kadar
 */
public record Booking(
        BookingId id,
        UUID customerId,
        HoldRef hold,
        Money price,
        BookingStatus status,
        Instant expiresAt,
        Instant createdAt) {

    public Booking {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(hold, "hold");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /**
     * Teklifle açılan rezervasyon. Teklif başka bir tutmanın ya da başka bir müşterinin olamaz (inventory denetler);
     * yine de olursa "tutma yok": başkasının tutmasına rezervasyon açılmaz.
     */
    public static Booking open(BookingId id, UUID customerId, HoldRef hold, HoldQuote quote, Instant now) {
        if (!quote.holdId().equals(hold.holdId()) || !quote.holderId().equals(customerId)) {
            throw holdNotFound(hold);
        }
        return new Booking(
                id,
                customerId,
                hold,
                quote.price(),
                BookingStatus.PENDING_PAYMENT,
                quote.expiresAt(),
                now.truncatedTo(ChronoUnit.MICROS));
    }

    /** Okunduğu andaki durum: ödeme bekleyen rezervasyonun tutması düştüyse {@link BookingStatus#EXPIRED}. */
    public BookingStatus statusAt(Instant now) {
        if (status == BookingStatus.PENDING_PAYMENT && !now.isBefore(expiresAt)) {
            return BookingStatus.EXPIRED;
        }
        return status;
    }

    /** Bu müşterinin bu tutma için açtığı rezervasyon mu: tekrarlanan istek ancak öyleyse aynı rezervasyonu alır. */
    public boolean isTheSameRequest(UUID customer, HoldRef requested) {
        return customerId.equals(customer) && hold.equals(requested);
    }

    /** Tutma yok, süresi doldu, satıldı ya da müşterinin değil; hangisi olduğu söylenmez. */
    public static BusinessException holdNotFound(HoldRef hold) {
        return new BusinessException(Reason.NOT_FOUND, "BKG-BUS-0001", hold.holdId());
    }
}
