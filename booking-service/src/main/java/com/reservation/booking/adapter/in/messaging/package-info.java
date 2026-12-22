/**
 * Ödemenin sonucu Kafka'dan, Avro ile (ADR-0074, koreografi): {@code payment.events} (payment-service'in şeması) ve
 * {@code inventory.events} (inventory-service'in şeması). Dinleyici olayı domain'in kavramına çevirir, giriş portunu
 * ({@code PaymentOutcomes}) çağırır.
 */
@NullMarked
package com.reservation.booking.adapter.in.messaging;

import org.jspecify.annotations.NullMarked;
