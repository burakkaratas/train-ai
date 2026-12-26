package com.reservation.booking.application.service;

import com.reservation.booking.domain.HoldKind;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Rezervasyonların iş sayacı (ADR-0062): {@code reservation.bookings}, {@code hold.kind} (slot, quantity, range) ve
 * {@code booking.outcome} (created, confirmed, failed, expired, cancelled) öznitelikleriyle; OpenTelemetry'nin {@code Meter} API'si.
 * Müşteri, tutma ve tutar öznitelik değil: sayaç "kaç" der, "hangisi" log ve izde (ADR-0060).
 */
@Component
class BookingMetrics {

    static final String INSTRUMENT = "reservation.bookings";
    static final AttributeKey<String> KIND = AttributeKey.stringKey("hold.kind");
    static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("booking.outcome");

    private final LongCounter bookings;

    BookingMetrics(OpenTelemetry openTelemetry) {
        this.bookings = openTelemetry
                .getMeter(BookingMetrics.class.getPackageName())
                .counterBuilder(INSTRUMENT)
                .setDescription("Rezervasyonlar: açılan, onaylanan, satılamayan, süresi dolan ve iptal edilen")
                .setUnit("{booking}")
                .build();
    }

    void created(HoldKind kind) {
        count(kind, "created");
    }

    void confirmed(HoldKind kind) {
        count(kind, "confirmed");
    }

    void failed(HoldKind kind) {
        count(kind, "failed");
    }

    void expired(HoldKind kind) {
        count(kind, "expired");
    }

    void cancelled(HoldKind kind) {
        count(kind, "cancelled");
    }

    private void count(HoldKind kind, String outcome) {
        bookings.add(1, Attributes.of(KIND, kind.name().toLowerCase(Locale.ROOT), OUTCOME, outcome));
    }
}
