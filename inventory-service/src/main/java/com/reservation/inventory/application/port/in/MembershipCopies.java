package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.Membership;

/** Üyeliğin sahibinden gelen son hâli kopyaya yazmak (ADR-0105). */
public interface MembershipCopies {

    /** Tekrar gelen ya da geç kalan eski sürüm kopyayı değiştirmez. */
    void apply(Membership membership);
}
