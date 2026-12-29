package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.out.HoldQuota;
import com.reservation.inventory.application.port.out.MembershipRepository;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Üyeliğin tutmaya etkisi, üç ayırma türünde ortak (ADR-0105): geçerli avantajlar ve açık tutma kotası.
 *
 * <p>Kota tutmadan önce ayrılır, tutma olmazsa geri verilir. İkisi tek adım olamaz: sayaç müşteriye, tutma etkinliğe
 * göre anahtarlanır, Redis Cluster'da ayrı yuvalardadır. Tersi (önce tut, sonra say) kotası dolmuş müşterinin slotu bir
 * an başkasına kapatmasına izin verirdi.
 *
 * <p>Sayaca ulaşılamazsa tutma sürer: kota adalet içindir, satışı durdurmaz (istek sınırıyla aynı karar, ADR-0077).
 */
@Component
@EnableConfigurationProperties(HoldProperties.class)
class MemberHolds {

    private static final Logger LOG = LoggerFactory.getLogger(MemberHolds.class);

    private final MembershipRepository memberships;
    private final HoldQuota quota;
    private final int baseLimit;

    MemberHolds(MembershipRepository memberships, HoldQuota quota, HoldProperties properties) {
        this.memberships = memberships;
        this.quota = quota;
        this.baseLimit = properties.maxOpen();
    }

    MemberBenefits benefits(UUID customer, ProviderId provider, Instant now) {
        return memberships
                .findValid(customer, provider, now)
                .map(membership -> membership.benefitsAt(now))
                .orElse(MemberBenefits.NONE);
    }

    /** Kotada yer ayırıp tutmayı dener; tutma olmazsa (ret ya da arıza) yeri geri verir. */
    <T> T counted(
            UUID customer,
            ProviderId provider,
            HoldId hold,
            MemberBenefits benefits,
            Instant expiresAt,
            Supplier<T> attempt) {
        reserve(customer, provider, hold, benefits, expiresAt);
        boolean placed = false;
        try {
            T result = attempt.get();
            placed = true;
            return result;
        } finally {
            if (!placed) {
                release(customer, provider, hold);
            }
        }
    }

    /** Kotadan yer ayırır; doluysa 409 {@code INV-BUS-0026}. */
    private void reserve(UUID customer, ProviderId provider, HoldId hold, MemberBenefits benefits, Instant expiresAt) {
        int limit = benefits.openHoldLimit(baseLimit);
        switch (quota.reserve(customer, provider, hold, limit, expiresAt)) {
            case RESERVED -> {
                // Yer ayrıldı.
            }
            case EXCEEDED -> throw new BusinessException(Reason.CONFLICT, "INV-BUS-0026", limit);
            case UNAVAILABLE -> LOG.warn("Hold quota unavailable, hold {} not counted", hold);
        }
    }

    void release(UUID customer, ProviderId provider, HoldId hold) {
        quota.release(customer, provider, hold);
    }
}
