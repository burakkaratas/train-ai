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
 * @param paymentFailure son ödeme denemesi neden alınamadı (ADR-0074): sağlayıcının ret nedeni ya da
 *     {@link #PROVIDER_UNREACHABLE}. Yalnızca ödeme bekleyen rezervasyonda; yeni deneme siler
 * @param version rezervasyonun sürümü (ADR-0082): açılınca 1, her durum değişikliğinde bir artar. Güncelleme bir
 *     önceki sürümle koşullu; olay sürümü taşır, okuma modeli son durumu bununla seçer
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
        Contact contact,
        @Nullable String paymentFailure,
        long version) {

    /** Ödeme sağlayıcısına ulaşılamadı, para alınmadı (saga'nın nedensiz REOPEN komutu); yeniden ödenebilir. */
    public static final String PROVIDER_UNREACHABLE = "provider-unreachable";

    /** Açılan rezervasyonun sürümü. */
    public static final long FIRST_VERSION = 1;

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
        if (version < FIRST_VERSION) {
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        }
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
                contact,
                null,
                FIRST_VERSION);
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
     * Müşteri ödemeyi istedi (ADR-0074): rezervasyon {@code PAYING}, sonucu payment'ın ve inventory'nin olayları getirir.
     * Önceki denemenin ret nedeni silinir. Yalnızca ödenebilir rezervasyon ({@link #requirePayable}).
     */
    public Booking paying() {
        requireStatus(BookingStatus.PENDING_PAYMENT);
        return with(BookingStatus.PAYING, null, null);
    }

    /**
     * Para alınamadı (ADR-0074): sağlayıcı reddetti ya da ona ulaşılamadı. Rezervasyon yeniden ödeme bekler; müşteri
     * nedeni görür, başka bir yöntemle ve yeni bir anahtarla dener.
     */
    public Booking paymentFailed(String reason) {
        Objects.requireNonNull(reason, "reason");
        requireStatus(BookingStatus.PAYING);
        return with(BookingStatus.PENDING_PAYMENT, null, reason);
    }

    /**
     * Ödeme gelmeden süresi doldu (ADR-0044): süre aşımı işi yazar. Yalnızca ödeme bekleyen rezervasyon düşer;
     * {@code PAYING} rezervasyonun sonucunu saga yazar (ADR-0076).
     */
    public Booking expired() {
        requireStatus(BookingStatus.PENDING_PAYMENT);
        return with(BookingStatus.EXPIRED, null, null);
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
        requireStatus(BookingStatus.PAYING);
        return with(next, payment, null);
    }

    /** Henüz kapanmamış: ödeme bekliyor ya da sonucu bekleniyor. */
    public boolean isOpen() {
        return status == BookingStatus.PENDING_PAYMENT || status == BookingStatus.PAYING;
    }

    private void requireStatus(BookingStatus expected) {
        if (status != expected) {
            // Use case durumu okuyup çağırır (yarışı koşullu güncelleme yakalar): buraya gelmek bir programlama hatası.
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        }
    }

    private Booking with(BookingStatus next, @Nullable UUID payment, @Nullable String failure) {
        return new Booking(
                id,
                customerId,
                providerId,
                hold,
                price,
                next,
                expiresAt,
                createdAt,
                payment,
                contact,
                failure,
                version + 1);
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
