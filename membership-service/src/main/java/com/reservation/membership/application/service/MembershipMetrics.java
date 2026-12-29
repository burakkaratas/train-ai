package com.reservation.membership.application.service;

import com.reservation.membership.domain.MembershipStatus;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Üyeliklerin iş sayacı (ADR-0062): {@code reservation.memberships{membership.status}}, geçilen durum başına. Para
 * alınamayan ödeme burada sayılmaz, payment'ın sayacında ({@code reservation.payments}).
 */
@Component
class MembershipMetrics {

    static final String INSTRUMENT = "reservation.memberships";
    static final AttributeKey<String> STATUS = AttributeKey.stringKey("membership.status");

    private final LongCounter memberships;

    MembershipMetrics(OpenTelemetry openTelemetry) {
        memberships = openTelemetry
                .getMeter(MembershipMetrics.class.getPackageName())
                .counterBuilder(INSTRUMENT)
                .setDescription("Üyelikler, geçtikleri duruma göre")
                .setUnit("{membership}")
                .build();
    }

    void reached(MembershipStatus status) {
        memberships.add(1, Attributes.of(STATUS, status.name().toLowerCase(Locale.ROOT)));
    }
}
