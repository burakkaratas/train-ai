/**
 * Satışın sonucu Kafka'ya, Avro ile (ADR-0074). Topic {@code inventory.events}; şema
 * {@code src/main/avro/SaleEvent.avsc}, sınıflar {@code com.reservation.events.inventory}.
 */
@NullMarked
package com.reservation.inventory.adapter.out.messaging;

import org.jspecify.annotations.NullMarked;
