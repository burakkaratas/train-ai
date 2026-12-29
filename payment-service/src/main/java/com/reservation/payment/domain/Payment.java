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
 * Bir ödeme (ADR-0047): konusunun (rezervasyon ya da üyelik dönemi, ADR-0104) parasının alınması. Bir konunun aynı anda en
 * çok bir etkin ({@link PaymentStatus#isActive()}) ödemesi olur; reddedilen ya da sağlayıcıya ulaşamayan ödemeden sonra yenisi açılır.
 *
 * @param subject neyin parası
 * @param customerId parayı ödeyen müşteri (token'daki {@code sub})
 * @param providerId konunun sağlayıcısı (ADR-0057): etkinliği, kaynağı ya da üyelik planını satan, raporlamanın güvenlik anahtarı.
 *     Ödeme sağlayıcısı değil (o {@code PaymentProvider}, işlemi {@code providerReference}). step-08.2'den beri
 *     zorunlu (sütun {@code NOT NULL}, V4)
 * @param method ödeme yöntemi; sahte sağlayıcıda sonucu seçer ({@code card-declined} gibi)
 * @param requestKey ödemeyi isteyen komutun anahtarı (ADR-0074); HTTP ile açılan ödemede yok. Üyelik ücretinin sonucunda
 *     geri döner: isteyen, sonucun hangi denemesine ait olduğunu bilir (ADR-0104)
 * @param declineReason {@link PaymentStatus#DECLINED} ise sağlayıcının nedeni
 * @param providerReference {@link PaymentStatus#CAPTURED} olduysa sağlayıcıdaki işlemin kimliği; iade onunla yapılır
 * @param version ödemenin sürümü (ADR-0082): açılınca 1, her durum değişikliğinde bir artar. Güncelleme bir önceki
 *     sürümle koşullu; olay sürümü taşır, okuma modeli aynı durum değişikliğini bununla bir kez sayar
 */
public record Payment(
        PaymentId id,
        PaymentSubject subject,
        UUID customerId,
        UUID providerId,
        Money amount,
        String method,
        @Nullable String requestKey,
        PaymentStatus status,
        @Nullable String declineReason,
        @Nullable String providerReference,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    /** Açılan ödemenin sürümü. */
    public static final long FIRST_VERSION = 1;

    public Payment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (version < FIRST_VERSION) {
            throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        }
    }

    /** Sağlayıcıya gitmeden önce yazılan ödeme: sağlayıcının yanıtı ne olursa olsun bir kaydı vardır. */
    public static Payment pending(
            PaymentId id,
            PaymentSubject subject,
            UUID customerId,
            UUID providerId,
            Money amount,
            String method,
            @Nullable String requestKey,
            Instant now) {
        Instant at = now.truncatedTo(ChronoUnit.MICROS);
        return new Payment(
                id,
                subject,
                customerId,
                providerId,
                amount,
                method,
                requestKey,
                PaymentStatus.PENDING,
                null,
                null,
                at,
                at,
                FIRST_VERSION);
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

    /**
     * İade sağlayıcıya ulaşamadı: durum önce yazılmıştı, geri alınır; para hâlâ alınmış ({@code CAPTURED}). Geri alma da
     * bir durum değişikliği, yeni sürüm (ADR-0082): eski satırı geri yazmak sürümü geriye götürürdü.
     */
    public Payment refundUndone(Instant now) {
        return next(PaymentStatus.REFUNDED, PaymentStatus.CAPTURED, null, providerReference, now);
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
                subject,
                customerId,
                providerId,
                amount,
                method,
                requestKey,
                to,
                reason,
                reference,
                createdAt,
                now.truncatedTo(ChronoUnit.MICROS),
                version + 1);
    }
}
