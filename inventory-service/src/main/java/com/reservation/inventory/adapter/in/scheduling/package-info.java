/**
 * Gelen zamanlanmış iş adapter'ı (ADR-0037): {@code @Scheduled} metotlar yalnızca burada durur.
 *
 * <p>Web controller'ı gibi bir giriş noktasıdır: tetiği (saat) bir use case çağrısına çevirir, iş kuralı içermez. İş her
 * kopyada çalışır; bu yüzden çağrılan use case aynı anda birkaç kez çalışsa da doğru kalmalıdır.
 */
@NullMarked
package com.reservation.inventory.adapter.in.scheduling;

import org.jspecify.annotations.NullMarked;
