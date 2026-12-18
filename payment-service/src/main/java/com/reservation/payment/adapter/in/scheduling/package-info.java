/**
 * Gelen zamanlanmış iş adapter'ı (ADR-0044): Quartz işleri. Tetiği (saat) bir use case çağrısına çevirir, iş kuralı
 * içermez. İş cluster'da tek kopyada ama "en az bir kez" çalışır: use case tekrarlansa da doğru kalmalıdır.
 */
@NullMarked
package com.reservation.payment.adapter.in.scheduling;

import org.jspecify.annotations.NullMarked;
