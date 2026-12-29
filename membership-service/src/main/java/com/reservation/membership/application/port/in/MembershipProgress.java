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
     * Vakti gelen üyelikler: sonucu gelmeyen ödeme yeniden istenir, süresinde ödenmeyen düşer, dönemi biten kapanır.
     *
     * @return ilerletilen üyelik sayısı
     */
    int processDue();
}
