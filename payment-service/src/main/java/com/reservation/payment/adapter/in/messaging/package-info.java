/**
 * Ödeme isteği ve satılamayan rezervasyon Kafka'dan, Avro ile (ADR-0074, koreografi): {@code booking.events}
 * (booking-service'in şeması) ve {@code inventory.events} (inventory-service'in şeması). Dinleyici olayı domain'in
 * kavramına çevirir, giriş portunu çağırır.
 */
@NullMarked
package com.reservation.payment.adapter.in.messaging;

import org.jspecify.annotations.NullMarked;
