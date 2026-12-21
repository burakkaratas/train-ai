package com.reservation.booking.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir rezervasyon (ADR-0046): müşterinin inventory'deki bir tutmasına bağlı, ödeme bekleyen kayıt. Bir tutmanın en çok
 * bir rezervasyonu olur; tekrarlanan istek aynı rezervasyonu bulur.
 *
 * @param customerId rezervasyonu yapan ve tutmayı yapan kullanıcı (token'daki {@code sub})
 * @param providerId satan sağlayıcı (ADR-0057), inventory'nin teklifinden: raporlamanın güvenlik anahtarı. Her
 *     rezervasyonda var (step-08.2'nin daraltması, V6)
 * @param price inventory'nin teklifindeki fiyat; satış da aynı fiyatı yazar
 * @param expiresAt tutmanın bitişi; ödeme bu ana kadar
 * @param paymentId payment-service'teki ödeme: rezervasyon ödendiyse ({@code CONFIRMED}) ya da ödenip satılamadıysa
 *     ({@code FAILED})
 * @param contact bildirimin alıcısı (ADR-0072): rezervasyonu açan kullanıcının e-postası ve dili
 */
public record Booking(
        BookingId id,
        UUID customerId,
        UUID providerId,
        HoldRef hold,
        Money price,
        BookingStatus status,
        Instant expiresAt,
        Instant createdAt,
        @Nullable UUID paymentId,
        Contact contact) {

    public Booking {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(hold, "hold");
        Objects.requireNonNull(price, "price");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(contact, "contact");
    }

    /**
     * Teklifle açılan rezervasyon. Teklif başka bir tutmanın ya da başka bir müşterinin olamaz (inventory denetler);
     * yine de olursa "tutma yok": başkasının tutmasına rezervasyon açılmaz.
     */
    public static Booking open(
            BookingId id, UUID customerId, Contact contact, HoldRef hold, HoldQuote quote, Instant now) {
        if (!quote.holdId().equals(hold.holdId()) || !quote.holderId().equals(customerId)) {
            throw holdNotFound(hold);
        }
        return new Booking(
                id,
                customerId,
                quote.providerId(),
                hold,
                quote.price(),
                BookingStatus.PENDING_PAYMENT,
                quote.expiresAt(),
                now.truncatedTo(ChronoUnit.MICROS),
                null,
                contact);
    }

    /**
     * Okunduğu andaki durum: ödeme bekleyen rezervasyonun tutması düştüyse {@link BookingStatus#EXPIRED}. Süre aşımı
     * işi ({@link #expired}) biraz sonra yazar; o ana kadar okuyan da aynı durumu görür.
     */
    public BookingStatus statusAt(Instant now) {
        if (status == BookingStatus.PENDING_PAYMENT && !now.isBefore(expiresAt)) {
            return BookingStatus.EXPIRED;
        }
        return status;
    }

    /**
     * Ödenebilir mi (ADR-0047): yalnızca ödeme bekleyen ve tutması düşmemiş rezervasyon. Değilse 409
     * ({@code BKG-BUS-0004}); para alınmaz.
     */
    public void requirePayable(Instant now) {
        BookingStatus current = statusAt(now);
        if (current != BookingStatus.PENDING_PAYMENT) {
            throw new BusinessException(Reason.CONFLICT, "BKG-BUS-0004", id.value(), current);
        }
    }

    /**
     * Ödeme gelmeden süresi doldu (ADR-0044): süre aşımı işi yazar. Yalnızca ödeme bekleyen rezervasyon düşer; işi çağıran
     * use case bunu, para alınmadığını payment'a sorarak bilir.
     */
    public Booking expired() {
        if (status != BookingStatus.PENDING_PAYMENT) {
            // Use case yalnızca ödeme bekleyen rezervasyonla çağırır: buraya gelmek bir programlama hatası.
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        }
        return new Booking(
                id, customerId, providerId, hold, price, BookingStatus.EXPIRED, expiresAt, createdAt, null, contact);
    }

    /** Para alındı, inventory sattı. */
    public Booking confirmed(UUID payment) {
        return paid(BookingStatus.CONFIRMED, payment);
    }

    /** Para alındı ama inventory satamadı; para iade edildi. */
    public Booking failed(UUID payment) {
        return paid(BookingStatus.FAILED, payment);
    }

    private Booking paid(BookingStatus next, UUID payment) {
        Objects.requireNonNull(payment, "payment");
        return new Booking(id, customerId, providerId, hold, price, next, expiresAt, createdAt, payment, contact);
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
