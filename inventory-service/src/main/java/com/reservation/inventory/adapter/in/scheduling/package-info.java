/**
 * Gelen zamanlanmış iş adapter'ı (ADR-0037, ADR-0044): Quartz işleri ve {@code @Scheduled} metotlar yalnızca burada
 * durur.
 *
 * <p>Web controller'ı gibi bir giriş noktasıdır: tetiği (saat) bir use case çağrısına çevirir, iş kuralı içermez. Quartz
 * işi cluster'da tek kopyada çalışır ama "en az bir kez": çağrılan use case tekrarlansa da doğru kalmalıdır.
 */
@NullMarked
package com.reservation.inventory.adapter.in.scheduling;

import org.jspecify.annotations.NullMarked;
