package com.reservation.payment.domain;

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
 * Bir ödeme (ADR-0047): bir rezervasyonun parasının alınması. Bir rezervasyonun aynı anda en çok bir etkin
 * ({@link PaymentStatus#isActive()}) ödemesi olur; reddedilen ya da sağlayıcıya ulaşamayan ödemeden sonra yenisi açılır.
 *
 * @param bookingId ödenen rezervasyon; booking-service'te, yabancı anahtar yok
 * @param customerId parayı ödeyen müşteri (token'daki {@code sub})
 * @param providerId rezervasyonun sağlayıcısı (ADR-0057): etkinliği ya da kaynağı satan, raporlamanın güvenlik anahtarı.
 *     Ödeme sağlayıcısı değil (o {@code PaymentProvider}, işlemi {@code providerReference}). step-05.15'ten önce
 *     açılmış ve henüz doldurulmamış ödemede boş
 * @param method ödeme yöntemi; sahte sağlayıcıda sonucu seçer ({@code card-declined} gibi)
 * @param declineReason {@link PaymentStatus#DECLINED} ise sağlayıcının nedeni
 * @param providerReference {@link PaymentStatus#CAPTURED} olduysa sağlayıcıdaki işlemin kimliği; iade onunla yapılır
 */
public record Payment(
        PaymentId id,
        UUID bookingId,
        UUID customerId,
        @Nullable UUID providerId,
        Money amount,
        String method,
        PaymentStatus status,
        @Nullable String declineReason,
        @Nullable String providerReference,
        Instant createdAt,
        Instant updatedAt) {

    public Payment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(bookingId, "bookingId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
    }

    /** Sağlayıcıya gitmeden önce yazılan ödeme: sağlayıcının yanıtı ne olursa olsun bir kaydı vardır. */
    public static Payment pending(
            PaymentId id,
            UUID bookingId,
            UUID customerId,
            @Nullable UUID providerId,
            Money amount,
            String method,
            Instant now) {
        Instant at = now.truncatedTo(ChronoUnit.MICROS);
        return new Payment(
                id, bookingId, customerId, providerId, amount, method, PaymentStatus.PENDING, null, null, at, at);
    }

    public Payment captured(String reference, Instant now) {
        return next(PaymentStatus.PENDING, PaymentStatus.CAPTURED, null, reference, now);
    }

    public Payment declined(String reason, Instant now) {
        return next(PaymentStatus.PENDING, PaymentStatus.DECLINED, reason, null, now);
    }

    public Payment failed(Instant now) {
        return next(PaymentStatus.PENDING, PaymentStatus.FAILED, null, null, now);
    }

    /** Yalnızca alınmış para geri verilir: 409 ({@code PAY-BUS-0003}). */
    public Payment refunded(Instant now) {
        return next(PaymentStatus.CAPTURED, PaymentStatus.REFUNDED, null, providerReference, now);
    }

    private Payment next(
            PaymentStatus from, PaymentStatus to, @Nullable String reason, @Nullable String reference, Instant now) {
        if (status != from) {
            if (to == PaymentStatus.REFUNDED) {
                throw new BusinessException(Reason.CONFLICT, "PAY-BUS-0003", id.value(), status);
            }
            // Yalnızca use case çağırır, yeni yazılmış PENDING ödemeyle: buraya gelmek bir programlama hatası.
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        }
        return new Payment(
                id,
                bookingId,
                customerId,
                providerId,
                amount,
                method,
                to,
                reason,
                reference,
                createdAt,
                now.truncatedTo(ChronoUnit.MICROS));
    }
}
