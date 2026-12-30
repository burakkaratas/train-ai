package com.reservation.reporting.domain;

/** Başlamış üyeliğin durumu (ADR-0104). Adlar tablodaki değer ({@code membership_current.status}). */
public enum MembershipState {
    ACTIVE,
    /** Dönemi bitti, yeni ücreti alınmadı; hâlâ üye. */
    PAST_DUE,
    EXPIRED,
    CANCELED;

    /** Üyelik kapandı; bundan sonra değişmez. */
    public boolean isEnded() {
        return this == EXPIRED || this == CANCELED;
    }
}
