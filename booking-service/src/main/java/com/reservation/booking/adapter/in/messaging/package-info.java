/**
 * Ödemenin sonucu Kafka'dan, Avro ile (ADR-0076, orkestrasyon): {@code booking.commands} (saga-service'in şeması).
 * Dinleyici komutu domain'in kavramına çevirir, giriş portunu ({@code PaymentOutcomes}) çağırır.
 */
@NullMarked
package com.reservation.booking.adapter.in.messaging;

import org.jspecify.annotations.NullMarked;
