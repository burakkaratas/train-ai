/**
 * Saga'nın komutları Kafka'dan, Avro ile (ADR-0076, orkestrasyon): {@code payment.commands} (saga-service'in şeması).
 * Dinleyici komutu domain'in kavramına çevirir, giriş portunu çağırır.
 */
@NullMarked
package com.reservation.payment.adapter.in.messaging;

import org.jspecify.annotations.NullMarked;
