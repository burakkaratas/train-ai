/**
 * Okuma modelinin beslenmesi (ADR-0082): {@code booking.events} ve {@code payment.events}'in toplu dinleyicileri. Avro
 * olayı alan değişikliğine çevrilir, parti tek seferde yazılır. Kafka'ya bağımlılık yalnızca bu pakette.
 */
@NullMarked
package com.reservation.reporting.adapter.in.messaging;

import org.jspecify.annotations.NullMarked;
