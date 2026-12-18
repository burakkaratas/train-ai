/**
 * Gelen olay adapter'ı (ADR-0043): uygulama olaylarının dinleyicileri yalnızca burada durur.
 *
 * <p>Web controller'ı ve zamanlanmış iş gibi bir giriş noktasıdır: olayı bir giriş portu çağrısına çevirir, iş kuralı
 * içermez. Dinleyici evresini açıkça yazar ({@code AFTER_COMMIT}); işlem dışında yayınlanan olay ona ulaşmaz.
 */
@NullMarked
package com.reservation.inventory.adapter.in.event;

import org.jspecify.annotations.NullMarked;
