package com.reservation.membership.application.port.in;

import com.reservation.membership.domain.MembershipId;
import java.util.UUID;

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

    /**
     * Hesabı silinen müşterinin açık üyeliklerini bitirir ({@code Membership#terminated}, ADR-0108).
     *
     * @return açık üyelik kalmadıysa {@code true}; ücretinin sonucu beklenen varsa {@code false}
     */
    boolean closeAll(UUID customerId);
}
