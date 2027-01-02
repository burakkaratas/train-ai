package com.reservation.notification.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

/**
 * Üyenin bildirimi (ADR-0106).
 *
 * @param amount bildirimin konusu olan dönemin ücreti; hatırlatmada yeni dönemin
 * @param validUntil ücreti alınmış son dönemin bitişi
 * @param payBy ücretin alınması gereken son an; ödeme alınamadıysa anlamlı
 * @param customerId alıcının kimliği; adresi bildirimde taşınmaz (ADR-0108)
 */
public record MembershipNotice(
        UUID eventId,
        Type type,
        UUID membershipId,
        UUID customerId,
        String planName,
        BigDecimal amount,
        Currency currency,
        Instant validUntil,
        Instant payBy)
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
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(planName, "planName");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(validUntil, "validUntil");
        Objects.requireNonNull(payBy, "payBy");
    }
}
