package com.reservation.membership.application.service;

import com.reservation.membership.domain.Membership.PaymentTerms;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * İlk ücretin süreleri (ADR-0104).
 *
 * @param window ücretin alınması için süre; dolunca üyelik düşer
 * @param resendAfter sonucu gelmeyen komutun yeniden gönderilme süresi
 */
@ConfigurationProperties("membership.payment")
record MembershipProperties(
        @DefaultValue("24h") Duration window,
        @DefaultValue("1m") Duration resendAfter) {

    PaymentTerms terms() {
        return new PaymentTerms(window, resendAfter);
    }
}
