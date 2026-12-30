package com.reservation.membership.application.port.out;

import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipNotice;
import java.time.Instant;

/** Çıkış portu: üyeliğin yayınladıkları (ADR-0104). Üyeliği yazan işlemin içinde çağrılır (outbox, ADR-0075). */
public interface MembershipMessages {

    /** Dönemin ücretini payment'tan ister; {@link Membership#paymentKey} ile, tekrarı para almaz. */
    void requestPayment(Membership membership, Instant issuedAt);

    /** Üyeliğin tam durumunu yayınlar. Hiç başlamamış üyelik yayınlanmaz. */
    void publish(Membership membership);

    /** Üyeye bildirim ister (ADR-0106); e-postayı notification-service gönderir. */
    void notify(MembershipNotice notice, Membership membership, String planName);
}
