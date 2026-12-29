package com.reservation.membership.adapter.in.messaging;

import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.membership.application.port.in.MembershipProgress;
import com.reservation.membership.domain.MembershipId;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** {@code membership-payment.events}: dönemin ücretinin sonucu (ADR-0104). Tanınmayan tür (şemanın evrimi) atlanır. */
@Component
class MembershipPaymentEventListener {

    static final String TOPIC = "membership-payment.events";

    /** Sağlayıcı neden vermediyse. */
    static final String DECLINED = "declined";

    /** Sağlayıcıya ulaşılamadı: para alınmadı. saga'nın rezervasyona yazdığı nedenle aynı. */
    static final String PROVIDER_UNREACHABLE = "provider-unreachable";

    private final MembershipProgress memberships;

    MembershipPaymentEventListener(MembershipProgress memberships) {
        this.memberships = memberships;
    }

    @KafkaListener(topics = TOPIC)
    void on(MembershipPaymentEvent event) {
        MembershipId id = new MembershipId(UUID.fromString(event.getMembershipId()));
        switch (event.getType()) {
            case CAPTURED -> memberships.captured(id, event.getPeriod());
            case DECLINED -> {
                String reason = event.getDeclineReason();
                memberships.paymentFailed(id, event.getRequestKey(), reason == null ? DECLINED : reason);
            }
            case FAILED -> memberships.paymentFailed(id, event.getRequestKey(), PROVIDER_UNREACHABLE);
            case UNKNOWN -> {
                // payment yeni bir sonuç ekledi: bu sürüm onu tanımıyor, şema evriminin beklenen hali.
            }
        }
    }
}
