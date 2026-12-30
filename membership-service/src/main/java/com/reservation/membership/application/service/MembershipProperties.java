package com.reservation.membership.application.service;

import com.reservation.membership.domain.MembershipTerms;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Üyeliğin süreleri: ücret (ADR-0104) ve yenileme (ADR-0106). Anlamları {@link MembershipTerms}'te.
 */
@ConfigurationProperties("membership")
record MembershipProperties(
        @DefaultValue Payment payment, @DefaultValue Renewal renewal) {

    record Payment(
            @DefaultValue("24h") Duration window,
            @DefaultValue("1m") Duration resendAfter) {}

    record Renewal(
            @DefaultValue("7d") Duration reminder,
            @DefaultValue("1d") Duration retryAfter,
            @DefaultValue("7d") Duration grace) {}

    MembershipTerms terms() {
        return new MembershipTerms(
                payment.window(), payment.resendAfter(), renewal.reminder(), renewal.retryAfter(), renewal.grace());
    }
}
