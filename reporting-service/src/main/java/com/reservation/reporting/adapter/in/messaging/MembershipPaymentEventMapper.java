package com.reservation.reporting.adapter.in.messaging;

import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.reporting.domain.MembershipFee;
import java.math.BigDecimal;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Üyelik ücretinin olayından gelire (ADR-0107), elle (ADR-0071). Sağlayıcı ve tutar step-15.7'de olaya eklendi (varsayılanı
 * {@code null}): onlarsız ücret kapsamlanamaz ve toplanamaz, DLT'ye gider ({@code RPT-SYS-0001}).
 */
final class MembershipPaymentEventMapper {

    private MembershipPaymentEventMapper() {}

    /** Yalnızca alınan ücret: reddedilen, alınamayan ve tanınmayan ({@code UNKNOWN}) sonuçta {@code null}. */
    static @Nullable MembershipFee fee(MembershipPaymentEvent event) {
        return switch (event.getType()) {
            case CAPTURED -> captured(event);
            case DECLINED, FAILED, UNKNOWN -> null;
        };
    }

    private static MembershipFee captured(MembershipPaymentEvent event) {
        String provider = event.getProviderId();
        if (provider == null) {
            throw EventBatch.missing("providerId");
        }
        BigDecimal amount = event.getAmount();
        String currency = event.getCurrency();
        if (amount == null || currency == null) {
            throw EventBatch.missing("amount");
        }
        return new MembershipFee(
                UUID.fromString(event.getPaymentId()),
                UUID.fromString(event.getMembershipId()),
                UUID.fromString(provider),
                event.getPeriod(),
                amount,
                currency,
                event.getOccurredAt(),
                UUID.fromString(event.getEventId()));
    }
}
