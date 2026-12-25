package com.reservation.platform.scheduling;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.TimeZone;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.SimpleTrigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;

/**
 * Quartz işlerinin ve tetiklerinin iki türü (ADR-0044); her biri kendi misfire kuralıyla. Servis Quartz'ın
 * kurucularını doğrudan değil bunları kullanır: kural her serviste aynı ve açıkça yazılı.
 *
 * <h2>Tekrarlayan iş</h2>
 *
 * "Her 5 dakikada bir süresi geçen tutmaları sil". Tanım ve tetik birer bean; Spring Boot açılışta zamanlayıcıya yazar:
 *
 * <pre>{@code
 * @Bean
 * JobDetail expiredHoldPurge() {
 *     return ScheduledJobs.recurringJob(ExpiredHoldPurgeJob.class, "expired-hold-purge");
 * }
 *
 * @Bean
 * Trigger expiredHoldPurgeTrigger(JobDetail expiredHoldPurge) {
 *     return ScheduledJobs.every(expiredHoldPurge, Duration.ofMinutes(5));
 * }
 * }</pre>
 *
 * <ul>
 *   <li>Cluster'da her turda bir kez, tek bir kopyada çalışır. İş sınıfına {@code @DisallowConcurrentExecution}
 *       yazılır: önceki tur bitmeden (başka bir kopyada bile) yenisi başlamaz.
 *   <li><b>Misfire: sonrakini bekle</b> ({@code NextWithRemainingCount}). Servis bir saat kapalı kaldıysa kaçan 12 tur
 *       arka arkaya çalışmaz; bir sonraki tur zamanında çalışır. Tekrarlayan iş zaten "o ana kadar birikeni" işler.
 *   <li>Kurtarma yok: yarım kalan tur bir sonraki turda yeniden yapılır.
 * </ul>
 *
 * <h2>Tek seferlik, varlığa bağlı iş</h2>
 *
 * "Rezervasyon X'in süresi 10:15'te dolar". İş bir kez tanımlanır (kalıcı, tetiksiz), her varlık için bir tetik
 * planlanır; tetiğin adı varlığın kimliğidir, aynı varlık ikinci kez planlanınca tetik yenilenir:
 *
 * <pre>{@code
 * scheduler.scheduleJob(ScheduledJobs.once(EXPIRY, TriggerKey.triggerKey(bookingId, "booking-expiry"), expiresAt));
 * }</pre>
 *
 * <ul>
 *   <li><b>Misfire: hemen çalıştır</b> ({@code FireNow}). Servis 10:15'te kapalıydıysa açılınca çalışır; o anı
 *       kaçırmak işi hiç yapmamak demek.
 *   <li><b>Kurtarma</b> ({@code requestsRecovery}): iş çalışırken kopya ölürse öbür kopya işi yeniden çalıştırır.
 *       Quartz "en az bir kez" çalıştırır; iş idempotent yazılır.
 * </ul>
 *
 * <h2>Hangisi</h2>
 *
 * Tek seferlik tetiği kurmak ve silmek Quartz'ın küme kilidini ({@code QRTZ_LOCKS}, {@code TRIGGER_ACCESS}, satır kilidi)
 * alır: bütün kopyaların bütün kurmaları o satırda sıraya girer. Varlık sık açılıp kapanıyorsa (her rezervasyon) bu
 * kilit isteğin yolundadır; step-11'in ölçümünde booking'in en pahalı sorgusuydu (#65). O durumda tekrarlayan bir
 * tarama ("süresi dolanları kapat", indeksli sorgu) seçilir: kilit turda bir kez alınır. Tek seferlik tetik seyrek
 * olaylara ve saniyesi önemli olana kalır.
 */
public final class ScheduledJobs {

    /** Tekrarlayan işlerin grubu. */
    public static final String RECURRING = "recurring";

    /**
     * Tek seferlik tetiğin taşıdığı varlık kimliği. Tetiğin adı yetmez: düğüm ölünce iş başka bir adla
     * ({@code recover_...}) bir kurtarma tetiğiyle yeniden çalışır; veri o tetiğe de kopyalanır.
     */
    public static final String ENTITY = "entity";

    private ScheduledJobs() {}

    /** Tekrarlayan işin tanımı: kalıcı, kurtarmasız. */
    public static JobDetail recurringJob(Class<? extends Job> type, String name) {
        return JobBuilder.newJob(type)
                .withIdentity(name, RECURRING)
                .storeDurably()
                .requestRecovery(false)
                .build();
    }

    /**
     * Tekrarlayan işin tetiği: ilk tur bir aralık sonra, sonra her aralıkta. Kaçırılan turlar çalışmaz, sonraki
     * beklenir.
     */
    public static SimpleTrigger every(JobDetail job, Duration interval) {
        return TriggerBuilder.newTrigger()
                .forJob(job)
                .withIdentity(job.getKey().getName(), RECURRING)
                .startAt(Date.from(Instant.now().plus(interval)))
                .withSchedule(SimpleScheduleBuilder.simpleSchedule()
                        .withIntervalInMilliseconds(interval.toMillis())
                        .repeatForever()
                        .withMisfireHandlingInstructionNextWithRemainingCount())
                .build();
    }

    /**
     * Her gün aynı saatte (UTC) çalışan tekrarlayan işin tetiği (ADR-0087): ör. dünün mutabakatı gece 03:00'te. Saat
     * dilimi açıkça UTC; sunucunun yereline kalmaz. Kaçırılan tur (zamanlayıcı o saatte kapalıydı) açılınca bir kez
     * çalışır, birikmiş turlar art arda çalışmaz (cron'un {@code FireAndProceed} kuralı).
     */
    public static CronTrigger dailyAt(JobDetail job, LocalTime atUtc) {
        return TriggerBuilder.newTrigger()
                .forJob(job)
                .withIdentity(job.getKey().getName(), RECURRING)
                .withSchedule(CronScheduleBuilder.dailyAtHourAndMinute(atUtc.getHour(), atUtc.getMinute())
                        .inTimeZone(TimeZone.getTimeZone(ZoneOffset.UTC))
                        .withMisfireHandlingInstructionFireAndProceed())
                .build();
    }

    /** Tek seferlik tetiğin varlığı: ilk çalıştırmada da kurtarmada da aynı. */
    public static String entityOf(JobExecutionContext context) {
        return context.getMergedJobDataMap().getString(ENTITY);
    }

    /** Varlığa bağlı işin tanımı: kalıcı (tetiği olmasa da durur), kurtarmalı. */
    public static JobDetail onDemandJob(Class<? extends Job> type, JobKey key) {
        return JobBuilder.newJob(type)
                .withIdentity(key)
                .storeDurably()
                .requestRecovery(true)
                .build();
    }

    /**
     * Varlığa bağlı işin tek seferlik tetiği: {@code at} anında bir kez; kaçırıldıysa hemen. Tetiğin adı varlığın
     * kimliğidir; iş onu {@link #entityOf} ile okur.
     */
    public static SimpleTrigger once(JobKey job, TriggerKey key, Instant at) {
        return TriggerBuilder.newTrigger()
                .forJob(job)
                .withIdentity(key)
                .usingJobData(ENTITY, key.getName())
                .startAt(Date.from(at))
                .withSchedule(SimpleScheduleBuilder.simpleSchedule().withMisfireHandlingInstructionFireNow())
                .build();
    }
}
