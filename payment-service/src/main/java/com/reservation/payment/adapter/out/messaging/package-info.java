/**
 * Ödemenin sonucu Kafka'ya, Avro ile (ADR-0074). Topic'ler {@code payment.events} ve {@code membership-payment.events}
 * (ADR-0104); şemalar {@code src/main/avro}, sınıflar {@code com.reservation.events.payment}.
 */
@NullMarked
package com.reservation.payment.adapter.out.messaging;

import org.jspecify.annotations.NullMarked;
