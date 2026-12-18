package com.reservation.platform.scheduling;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Kopya başına zamanlanmış işler (ADR-0037): servis bir metoda {@code @Scheduled} yazar, başka bir şey gerekmez.
 * Zamanlayıcıyı (thread, kapanışta bekleme) Spring Boot kurar.
 *
 * <p>Bir kez çalışması gereken iş ({@code @Scheduled} değil) Quartz'la yazılır (ADR-0044, {@link ScheduledJobs}): o
 * cluster'da tek kopyada çalışır, tetiği veritabanında durur. {@code @Scheduled} yalnızca her kopyada ayrı ayrı
 * çalışması gereken iş içindir (ör. kopyanın kendi belleğindeki bir önbelleği yenilemek).
 *
 * <p>Kurallar:
 *
 * <ul>
 *   <li><b>Yer:</b> {@code @Scheduled} metotları ve Quartz işleri yalnızca {@code adapter.in.scheduling} paketinde
 *       (ArchUnit {@code SCHEDULED_JOBS_ARE_INBOUND_ADAPTERS}, {@code QUARTZ_JOBS_ARE_INBOUND_ADAPTERS}). Zamanlayıcı
 *       bir HTTP isteği gibi dışarıdan gelen bir tetiktir; iş bir giriş portunu çağırır, kuralı use case uygular.
 *   <li><b>Her kopyada çalışır.</b> Servisin üç kopyası varsa {@code @Scheduled} iş üç kez çalışır.
 *   <li><b>Kapatılabilir:</b> {@code reservation.scheduling.enabled=false} (ör. bir testte).
 * </ul>
 */
@AutoConfiguration
@ConditionalOnBooleanProperty(name = "reservation.scheduling.enabled", matchIfMissing = true)
@EnableScheduling
public class ReservationSchedulingAutoConfiguration {}
