package com.reservation.notification.domain;

import java.util.UUID;

/** Bir olaydan doğan bildirim: rezervasyonun (ADR-0072) ya da üyeliğin (ADR-0106). */
public sealed interface Notice permits BookingNotice, MembershipNotice {

    /** Olayın kimliği: aynı olay ikinci kez gelirse (yeniden deneme, yeniden yayın) bildirim tekrarlanmaz. */
    UUID eventId();

    /** Alıcının kimliği (JWT {@code sub}). Adresi ve dili gönderirken kimlik sağlayıcıdan okunur (ADR-0108). */
    UUID customerId();
}
