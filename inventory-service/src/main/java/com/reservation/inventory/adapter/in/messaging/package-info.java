/**
 * Saga'nın satış komutu Kafka'dan, Avro ile (ADR-0076, orkestrasyon): {@code inventory.commands} (saga-service'in
 * şeması). Dinleyici komutu domain'in kavramına çevirir, giriş portunu ({@code BookingSales}) çağırır.
 */
@NullMarked
package com.reservation.inventory.adapter.in.messaging;

import org.jspecify.annotations.NullMarked;
