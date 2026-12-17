/**
 * Gelen web adapter'ı (hexagonal mimari, ADR-0010): REST controller'lar.
 *
 * <p>Controller'lar HTTP'yi çevirir: isteği bir use case çağrısına ({@code application.port.in}), sonucu HTTP yanıtına
 * dönüştürür. İş kuralı içermez.
 *
 * <p>Dikkat: {@code @NullMarked} alt paketlere miras kalmaz; her pakette ayrıca tanımlanır. Unutulursa
 * {@code ReservationArchitectureRules.CODE_IS_NULL_MARKED} kuralı build'i kırar.
 */
@NullMarked
package com.reservation.inventory.adapter.in.web;

import org.jspecify.annotations.NullMarked;
