package com.reservation.payment.application.service;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.LongCounter;
import org.springframework.stereotype.Component;

/**
 * Ödemelerin iş sayacı (ADR-0062): {@code reservation.payments}, {@code payment.result} (captured, declined, failed,
 * refunded) ve {@code payment.reason} (reddin sağlayıcı nedeni; başka sonuçlarda {@code none}) öznitelikleriyle;
 * OpenTelemetry'nin {@code Meter} API'si. Aynı addaki her seride aynı öznitelik anahtarları olmalı (Prometheus):
 * {@code payment.reason} hep yazılır. Tutar ve para birimi öznitelik değil.
 */
@Component
class PaymentMetrics {

    static final String INSTRUMENT = "reservation.payments";
    static final AttributeKey<String> RESULT = AttributeKey.stringKey("payment.result");
    static final AttributeKey<String> REASON = AttributeKey.stringKey("payment.reason");
    static final String NO_REASON = "none";

    private final LongCounter payments;

    PaymentMetrics(OpenTelemetry openTelemetry) {
        this.payments = openTelemetry
                .getMeter(PaymentMetrics.class.getPackageName())
                .counterBuilder(INSTRUMENT)
                .setDescription("Ödemeler: alınan, reddedilen, sağlayıcıya ulaşılamayan ve iade edilen")
                .setUnit("{payment}")
                .build();
    }

    void captured() {
        count("captured", NO_REASON);
    }

    void declined(String reason) {
        count("declined", reason);
    }

    void failed() {
        count("failed", NO_REASON);
    }

    void refunded() {
        count("refunded", NO_REASON);
    }

    private void count(String result, String reason) {
        payments.add(1, Attributes.of(RESULT, result, REASON, reason));
    }
}
