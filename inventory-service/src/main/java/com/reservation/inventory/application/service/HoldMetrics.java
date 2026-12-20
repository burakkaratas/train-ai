package com.reservation.inventory.application.service;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Tutmaların iş sayacı (ADR-0062): {@code reservation.holds}, {@code hold.kind} (slot, quantity, range) ve
 * {@code hold.outcome} (created, released, confirmed, expired) öznitelikleriyle; OpenTelemetry'nin {@code Meter} API'si.
 * Kimlik, tutan, bölüm öznitelik değil: sayaç "kaç" der, "hangisi" log ve izde (ADR-0060). Slot tutmasının süresi
 * Redis'te dolar (TTL), sayılmaz; süresi dolan satırları temizlik işi ({@link ExpiredHoldService}) sayar.
 */
@Component
class HoldMetrics {

    static final String INSTRUMENT = "reservation.holds";
    static final AttributeKey<String> KIND = AttributeKey.stringKey("hold.kind");
    static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("hold.outcome");

    enum Kind {
        SLOT,
        QUANTITY,
        RANGE
    }

    private final LongCounter holds;

    HoldMetrics(OpenTelemetry openTelemetry) {
        this.holds = openTelemetry
                .getMeter(HoldMetrics.class.getPackageName())
                .counterBuilder(INSTRUMENT)
                .setDescription("Tutmalar: açılan, bırakılan, satılan ve süresi dolan")
                .setUnit("{hold}")
                .build();
    }

    void created(Kind kind) {
        count(kind, "created", 1);
    }

    void released(Kind kind) {
        count(kind, "released", 1);
    }

    void confirmed(Kind kind) {
        count(kind, "confirmed", 1);
    }

    void expired(Kind kind, int holds) {
        if (holds > 0) {
            count(kind, "expired", holds);
        }
    }

    private void count(Kind kind, String outcome, int amount) {
        holds.add(amount, Attributes.of(KIND, kind.name().toLowerCase(Locale.ROOT), OUTCOME, outcome));
    }
}
