package com.reservation.notification.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Üyenin bildirimi (ADR-0106).
 *
 * @param amount bildirimin konusu olan dönemin ücreti; hatırlatmada yeni dönemin
 * @param validUntil ücreti alınmış son dönemin bitişi
 * @param payBy ücretin alınması gereken son an; ödeme alınamadıysa anlamlı
 * @param email alıcı; yoksa bildirim gönderilmez. Kişisel veri: {@link #toString()} göstermez
 */
public record MembershipNotice(
        UUID eventId,
        Type type,
        UUID membershipId,
        String planName,
        BigDecimal amount,
        Currency currency,
        Instant validUntil,
        Instant payBy,
        @Nullable String email,
        Locale locale)
        implements Notice {

    /** Üyelik başladı, yakında yenilenecek, yenileme ücreti alınamadı, sona erdi. */
    public enum Type {
        WELCOME,
        RENEWAL_REMINDER,
        PAYMENT_FAILED,
        EXPIRED
    }

    public MembershipNotice {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(planName, "planName");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(validUntil, "validUntil");
        Objects.requireNonNull(payBy, "payBy");
        Objects.requireNonNull(locale, "locale");
    }

    @Override
    public String toString() {
        return "MembershipNotice[eventId=" + eventId + ", type=" + type + ", membershipId=" + membershipId + ", email="
                + (email == null ? "null" : "***") + ", locale=" + locale + "]";
    }
}
