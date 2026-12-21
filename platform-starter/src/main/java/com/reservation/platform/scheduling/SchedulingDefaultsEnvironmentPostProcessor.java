package com.reservation.platform.scheduling;

import com.reservation.platform.profile.ReservationProfiles;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Quartz'ın varsayılanları (ADR-0044): veritabanı olan serviste zamanlayıcı cluster'dır. Tetikler ve işler servisin
 * şemasındaki {@code qrtz_*} tablolarında durur; servisin bütün kopyaları aynı tablolarla tek bir zamanlayıcı gibi
 * çalışır, bir tetik bir kez ve tek bir kopyada çalışır. Servis hiçbir şey yazmaz; Quartz'ı build-logic
 * {@code reservation.persistence} getirir.
 *
 * <ul>
 *   <li><b>JDBC JobStore</b>, uygulamanın {@code DataSource}'u ile. Tabloları platformun Flyway göçü açar
 *       ({@code V3__create_quartz_tables.sql}); Quartz kendisi açmaz ({@code initialize-schema=never}, ADR-0023).
 *   <li><b>Cluster:</b> her kopya kendine bir ad alır ({@code instanceId=AUTO}: makine adı ve zaman), aralıklarla
 *       {@code qrtz_scheduler_state}'e "yaşıyorum" yazar. Yazmayı bırakan kopyanın yarım kalan işleri öbür kopyada
 *       yeniden çalışır ({@code requestsRecovery}). Tetiği hangi kopyanın alacağına {@code qrtz_locks} satır kilidi
 *       karar verir; tetik alınırken kilit tutulur ({@code acquireTriggersWithinLock}).
 *   <li><b>Zamanlayıcının adı şemanın adı:</b> {@code qrtz_*} satırları {@code sched_name} ile ayrılır. Aynı şemayı
 *       paylaşan kopyalar aynı adla aynı cluster'dır.
 *   <li><b>Misfire:</b> zamanı {@value #MISFIRE_THRESHOLD_MILLIS} ms'den çok geçmiş tetik "kaçırılmış" sayılır ve işin
 *       kuralıyla işlenir ({@link ScheduledJobs}).
 *   <li><b>Sınırlı thread havuzu:</b> {@value #THREAD_COUNT} iş aynı anda. İşler kısa tutulur; uzun iş havuzu tutar,
 *       öbür tetikler gecikir.
 *   <li><b>Kapanış:</b> çalışan işler bitene kadar beklenir. Uygulama açılırken servisin tanımladığı işler ve tetikler
 *       tablodakilerin üstüne yazılır: aralığı değişen bir iş dağıtımla güncellenir.
 * </ul>
 *
 * <p>Saatler: düğümler birbirinin saatine güvenir (son "yaşıyorum" ne zaman yazıldı). Saati kayan düğüm cluster'ı
 * bozar; konteyner ortamında saat eşitlemesi varsayılır (Quartz belgesi).
 *
 * <p>Şema yoksa (gateway) hiçbir şey eklenmez. AOT cache eğitim koşusunda da ({@code training}, ADR-0067) eklenmez:
 * veritabanı yoktur, Quartz bellekte kalır ve {@code isClustered} gibi JDBC JobStore ayarları {@code RAMJobStore}'da
 * setter bulamayıp açılışı düşürürdü (imaj alınırken görüldü). Kaynak <b>en düşük önceliğe</b> eklenir: servisin
 * {@code application.yaml}'ı ve ortam değişkenleri her zaman üstün gelir.
 */
public final class SchedulingDefaultsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "reservationSchedulingDefaults";
    static final String SCHEMA = "reservation.persistence.schema";
    static final String QUARTZ = "spring.quartz.properties.org.quartz.";

    /** Kopyanın "yaşıyorum" yazma aralığı; durmuş kopya en geç bunun birkaç katında fark edilir. */
    static final int CLUSTER_CHECKIN_INTERVAL_MILLIS = 7500;

    /** Zamanı bu kadar geçmiş tetik kaçırılmış sayılır (Quartz'ın varsayılanı). */
    static final int MISFIRE_THRESHOLD_MILLIS = 60_000;

    /** Aynı anda çalışabilecek iş sayısı. */
    static final int THREAD_COUNT = 4;

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String schema = environment.getProperty(SCHEMA);
        if (schema == null || ReservationProfiles.isTraining(environment)) {
            return;
        }
        Map<String, Object> defaults = new LinkedHashMap<>();
        defaults.put("spring.quartz.job-store-type", "jdbc");
        defaults.put("spring.quartz.jdbc.initialize-schema", "never");
        defaults.put("spring.quartz.scheduler-name", schema);
        defaults.put("spring.quartz.wait-for-jobs-to-complete-on-shutdown", true);
        defaults.put("spring.quartz.overwrite-existing-jobs", true);
        defaults.put(QUARTZ + "scheduler.instanceId", "AUTO");
        defaults.put(QUARTZ + "jobStore.isClustered", true);
        defaults.put(QUARTZ + "jobStore.clusterCheckinInterval", CLUSTER_CHECKIN_INTERVAL_MILLIS);
        defaults.put(QUARTZ + "jobStore.acquireTriggersWithinLock", true);
        defaults.put(QUARTZ + "jobStore.driverDelegateClass", "org.quartz.impl.jdbcjobstore.PostgreSQLDelegate");
        defaults.put(QUARTZ + "jobStore.misfireThreshold", MISFIRE_THRESHOLD_MILLIS);
        defaults.put(QUARTZ + "threadPool.threadCount", THREAD_COUNT);
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, defaults));
    }
}
