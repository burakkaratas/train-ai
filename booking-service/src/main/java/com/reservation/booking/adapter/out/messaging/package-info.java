/**
 * Rezervasyon olayları Kafka'ya, Avro ile (ADR-0072). Topic {@code booking.events}; şema
 * {@code src/main/avro/BookingEvent.avsc}, sınıflar {@code com.reservation.events.booking}.
 */
@NullMarked
package com.reservation.booking.adapter.out.messaging;

import org.jspecify.annotations.NullMarked;
