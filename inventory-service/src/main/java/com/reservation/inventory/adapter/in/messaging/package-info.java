/**
 * Rezervasyonun ayırması ve ödemenin sonucu Kafka'dan, Avro ile (ADR-0074, koreografi): {@code booking.events}
 * (booking-service'in şeması) ve {@code payment.events} (payment-service'in şeması). Dinleyici olayı domain'in
 * kavramına çevirir, giriş portunu ({@code BookingSales}) çağırır.
 */
@NullMarked
package com.reservation.inventory.adapter.in.messaging;

import org.jspecify.annotations.NullMarked;
