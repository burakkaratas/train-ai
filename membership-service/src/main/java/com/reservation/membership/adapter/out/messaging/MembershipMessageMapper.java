package com.reservation.membership.adapter.out.messaging;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.events.membership.MembershipNoticeEvent;
import com.reservation.events.membership.MembershipNoticeType;
import com.reservation.events.membership.MembershipPaymentCommand;
import com.reservation.events.membership.MembershipPaymentCommandType;
import com.reservation.events.membership.MembershipStatus;
import com.reservation.events.membership.Money;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipNotice;
import com.reservation.membership.domain.PlanTerms;
import com.reservation.membership.domain.PlanVersion;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/** Üyelikten Avro mesajına (ADR-0104), elle (ADR-0071'in eşleme kararı). */
final class MembershipMessageMapper {

    /** Avro şemasındaki ölçek (decimal, scale 2). */
    private static final int AMOUNT_SCALE = 2;

    /** Token'da dil yoksa: Keycloak'ın varsayılanı (ADR-0034). */
    private static final String DEFAULT_LOCALE = "tr";

    private MembershipMessageMapper() {}

    static MembershipPaymentCommand toCharge(Membership membership, UUID commandId, Instant issuedAt) {
        var price = membership.version().terms().price();
        return MembershipPaymentCommand.newBuilder()
                .setEventId(commandId.toString())
                .setType(MembershipPaymentCommandType.CHARGE)
                .setIssuedAt(issuedAt)
                .setMembershipId(membership.id().toString())
                .setPeriod(membership.period())
                .setCustomerId(membership.customerId().toString())
                .setProviderId(membership.providerId().value().toString())
                .setAmount(new Money(
                        price.amount().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY),
                        price.currency().getCurrencyCode()))
                .setMethod(membership.payment().method())
                .setRequestKey(membership.paymentKey())
                .build();
    }

    static MembershipEvent toEvent(Membership membership, Instant validUntil, UUID eventId) {
        PlanTerms terms = membership.version().terms();
        return MembershipEvent.newBuilder()
                .setEventId(eventId.toString())
                .setOccurredAt(membership.updatedAt())
                .setMembershipId(membership.id().toString())
                .setVersion(membership.revision())
                .setStatus(status(membership))
                .setCustomerId(membership.customerId().toString())
                .setProviderId(membership.providerId().value().toString())
                .setPlanId(membership.planId().toString())
                .setPlanVersion(membership.version().number())
                .setDiscountPercent(terms.discountPercent())
                .setEarlyAccessHours(terms.earlyAccessHours())
                .setMaxOpenHolds(terms.maxOpenHolds())
                .setValidUntil(validUntil)
                .setCancelRequested(membership.cancelRequestedAt() != null)
                .setStartedAt(membership.startedAt())
                .build();
    }

    static MembershipNoticeEvent toNotice(
            MembershipNotice notice, Membership membership, String planName, Instant validUntil, UUID eventId) {
        PlanVersion renewal = membership.renewal().version();
        var price = (renewal == null ? membership.version() : renewal).terms().price();
        String locale = membership.contact().locale();
        return MembershipNoticeEvent.newBuilder()
                .setEventId(eventId.toString())
                .setType(
                        switch (notice) {
                            case WELCOME -> MembershipNoticeType.WELCOME;
                            case RENEWAL_REMINDER -> MembershipNoticeType.RENEWAL_REMINDER;
                            case PAYMENT_FAILED -> MembershipNoticeType.PAYMENT_FAILED;
                            case EXPIRED -> MembershipNoticeType.EXPIRED;
                        })
                .setOccurredAt(membership.updatedAt())
                .setMembershipId(membership.id().toString())
                .setCustomerId(membership.customerId().toString())
                .setPlanName(planName)
                .setAmount(price.amount().setScale(AMOUNT_SCALE, RoundingMode.UNNECESSARY))
                .setCurrency(price.currency().getCurrencyCode())
                .setValidUntil(validUntil)
                .setPayBy(membership.payBy())
                .setEmail(membership.contact().email())
                .setLocale(locale == null ? DEFAULT_LOCALE : locale)
                .build();
    }

    private static MembershipStatus status(Membership membership) {
        return switch (membership.status()) {
            case ACTIVE -> MembershipStatus.ACTIVE;
            case PAST_DUE -> MembershipStatus.PAST_DUE;
            case EXPIRED -> MembershipStatus.EXPIRED;
            case CANCELED -> MembershipStatus.CANCELED;
            // Hiç başlamamış üyelik yayınlanmaz: buraya gelmek bir programlama hatası.
            case PENDING_PAYMENT -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
    }
}
