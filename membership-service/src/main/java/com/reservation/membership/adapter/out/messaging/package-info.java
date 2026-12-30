/**
 * Üyeliğin yayınladıkları Kafka'ya, Avro ile, outbox'tan (ADR-0075, ADR-0104): {@code membership.events},
 * {@code membership-notice.events} (ADR-0106) ve {@code membership-payment.commands}. Şemalar {@code src/main/avro}, sınıflar {@code com.reservation.events.membership}.
 */
@NullMarked
package com.reservation.membership.adapter.out.messaging;

import org.jspecify.annotations.NullMarked;
