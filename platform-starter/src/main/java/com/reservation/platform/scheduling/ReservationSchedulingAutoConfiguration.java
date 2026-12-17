package com.reservation.platform.scheduling;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Zamanlanmış işler her serviste açık (ADR-0037): servis bir metoda {@code @Scheduled} yazar, başka bir şey gerekmez.
 * Zamanlayıcıyı (thread, kapanışta bekleme) Spring Boot kurar.
 *
 * <p>Kurallar:
 *
 * <ul>
 *   <li><b>Yer:</b> {@code @Scheduled} metotları yalnızca {@code adapter.in.scheduling} paketinde (ArchUnit
 *       {@code SCHEDULED_JOBS_ARE_INBOUND_ADAPTERS}). Zamanlayıcı bir HTTP isteği gibi dışarıdan gelen bir tetiktir; iş
 *       bir giriş portunu çağırır, kuralı use case uygular.
 *   <li><b>Her kopyada çalışır.</b> Servisin üç kopyası varsa iş üç kez çalışır. İş bunu kaldırmalı (idempotent:
 *       "süresi geçenleri sil" üç kez çalışsa da aynı sonuç). Tek kopyada çalışması gereken bir iş gelirse dağıtık kilit
 *       (ShedLock gibi) o gün eklenir.
 *   <li><b>Kapatılabilir:</b> {@code reservation.scheduling.enabled=false} (ör. bir testte, ya da işleri yalnızca bir
 *       kopyada çalıştırmak için).
 * </ul>
 */
@AutoConfiguration
@ConditionalOnBooleanProperty(name = "reservation.scheduling.enabled", matchIfMissing = true)
@EnableScheduling
public class ReservationSchedulingAutoConfiguration {}
