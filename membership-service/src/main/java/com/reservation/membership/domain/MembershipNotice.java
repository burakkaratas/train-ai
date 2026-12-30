package com.reservation.membership.domain;

import java.util.Optional;

/** Üyeye bildirilen değişiklik (ADR-0106). Müşterinin ekranda gördüğü sonuç (ilk ücretin reddi, iptal) bildirilmez. */
public enum MembershipNotice {
    /** İlk ücret alındı, üyelik başladı. */
    WELCOME,
    /** Dönem bitiyor: hangi ücretle yenileneceği. */
    RENEWAL_REMINDER,
    /** Yeni dönemin ücreti alınamadı; yalnızca dönemin ilk denemesinde, sonraki denemeler sessiz. */
    PAYMENT_FAILED,
    /** Başlamış üyelik düştü: ücreti süresinde alınamadı ya da planı kapandı. */
    EXPIRED;

    /** Değişikliğin bildirimi; çoğunun yok. */
    public static Optional<MembershipNotice> of(Membership before, Membership after) {
        if (before.status() == MembershipStatus.PENDING_PAYMENT && after.status() == MembershipStatus.ACTIVE) {
            return Optional.of(WELCOME);
        }
        if (before.renewal().version() == null && after.renewal().version() != null) {
            return Optional.of(RENEWAL_REMINDER);
        }
        if (after.status() == MembershipStatus.PAST_DUE
                && after.payment().failure() != null
                && after.payment().attempt() == PeriodPayment.FIRST) {
            return Optional.of(PAYMENT_FAILED);
        }
        if (after.status() == MembershipStatus.EXPIRED && after.startedAt() != null) {
            return Optional.of(EXPIRED);
        }
        return Optional.empty();
    }
}
