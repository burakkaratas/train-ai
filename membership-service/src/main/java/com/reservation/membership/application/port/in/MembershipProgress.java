package com.reservation.membership.application.port.in;

import com.reservation.membership.domain.MembershipId;

/** Giriş portu: üyeliği müşteri dışında ilerletenler, payment'ın sonucu ve saat (ADR-0104). Hepsi tekrarlanabilir. */
public interface MembershipProgress {

    /** Dönemin ücreti alındı. */
    void captured(MembershipId id, int period);

    /**
     * Para alınamadı.
     *
     * @param paymentKey komuttaki anahtar; süren denemeninki değilse sonuç eskidir, atlanır
     */
    void paymentFailed(MembershipId id, String paymentKey, String reason);

    /**
     * Vakti gelen üyelikler ({@code Membership#elapsed}): sonucu gelmeyen ödeme, yenileme hatırlatması, dönem sonu,
     * yenileme ücretinin yeniden denenmesi ve süresinde ödenmeyen üyelik.
     *
     * @return ilerletilen üyelik sayısı
     */
    int processDue();
}
