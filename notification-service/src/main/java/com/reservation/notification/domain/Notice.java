package com.reservation.notification.domain;

import java.util.Locale;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Bir olaydan doğan bildirim: rezervasyonun (ADR-0072) ya da üyeliğin (ADR-0106). */
public sealed interface Notice permits BookingNotice, MembershipNotice {

    /** Olayın kimliği: aynı olay ikinci kez gelirse (yeniden deneme, yeniden yayın) bildirim tekrarlanmaz. */
    UUID eventId();

    /** Alıcı; yoksa bildirim gönderilmez. Kişisel veri: loga yazılmaz. */
    @Nullable
    String email();

    /** Bildirimin dili. */
    Locale locale();
}
