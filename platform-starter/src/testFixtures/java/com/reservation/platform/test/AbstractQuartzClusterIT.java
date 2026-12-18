package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.scheduling.ScheduledJobs;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.quartz.Job;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Quartz cluster'ı (ADR-0044), servisin kendi şemasında ve platformun ayarlarıyla: aynı veritabanında iki düğüm (iki
 * Spring bağlamı, iki zamanlayıcı) bir cluster gibi çalışır. Veritabanı olan her serviste tek satırlık bir alt sınıfla:
 *
 * <pre>{@code
 * class QuartzClusterIT extends AbstractQuartzClusterIT {}
 * }</pre>
 *
 * <p>Düğümler servisin uygulaması değil, yalnızca veritabanı ve Quartz'la açılan küçük bağlamlardır
 * ({@link QuartzClusterNode}); ayarlar platformun varsayılanlarından gelir (SchedulingDefaultsEnvironmentPostProcessor).
 * Testte değişen yalnızca süreler: düğüm 500 ms'de bir "yaşıyorum" yazar, tetik 1 saniye gecikince kaçırılmış sayılır.
 *
 * <p>Her test kendi adıyla bir zamanlayıcı açar ({@code qrtz_*} satırları {@code sched_name} ile ayrılır): servisin
 * kendi zamanlayıcısı ve öbür testler bu düğümlerin işlerini görmez. Satırlar test sonunda silinir.
 */
@SpringBootTest
public abstract class AbstractQuartzClusterIT {

    private static final Duration WAIT = Duration.ofSeconds(30);

    /** Düğümlerin birkaç kez "yaşıyorum" yazdığı süre (testte {@code clusterCheckinInterval} 500 ms). */
    private static final Duration LIVENESS_WINDOW = Duration.ofSeconds(2);

    /** Düğümlerin çalıştırdığı işlerin kaydı; zamanlayıcının adıyla ayrılır. */
    static final ConcurrentLinkedQueue<Run> RUNS = new ConcurrentLinkedQueue<>();

    /** Durdurulacak düğümde başlayıp bekleyen işler: zamanlayıcının adına göre. */
    static final Map<String, CountDownLatch> STARTED = new ConcurrentHashMap<>();

    static final Map<String, CountDownLatch> RELEASE = new ConcurrentHashMap<>();

    @Value("${reservation.persistence.schema}")
    protected String schema;

    @Autowired
    protected JdbcTemplate jdbc;

    private final String cluster = "cluster-test-" + UUID.randomUUID();
    private final List<ConfigurableApplicationContext> nodes = new ArrayList<>();

    /** Bir çalıştırma: hangi düğüm, hangi tetik, ne zaman planlanmıştı, ne zaman çalıştı. */
    record Run(
            String cluster,
            String trigger,
            String instance,
            @Nullable String entity,
            Instant scheduledFireTime,
            Instant fireTime,
            boolean recovering) {}

    /** Kaydeden iş. Bağımlılığı yok: hangi düğüm çalıştırırsa çalıştırsın aynı. */
    public static class RecordingJob implements Job {

        @Override
        public void execute(JobExecutionContext context) {
            try {
                Scheduler scheduler = context.getScheduler();
                RUNS.add(new Run(
                        scheduler.getSchedulerName(),
                        context.getTrigger().getKey().getName(),
                        scheduler.getSchedulerInstanceId(),
                        context.getMergedJobDataMap().getString(ScheduledJobs.ENTITY),
                        Objects.requireNonNull(context.getScheduledFireTime()).toInstant(),
                        context.getFireTime().toInstant(),
                        context.isRecovering()));
            } catch (SchedulerException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Kaydedip bekleyen iş: düğüm, iş çalışırken "ölür". Kurtarılan çalıştırma beklemez. */
    public static class BlockingJob extends RecordingJob {

        @Override
        public void execute(JobExecutionContext context) {
            super.execute(context);
            if (context.isRecovering()) {
                return;
            }
            try {
                String name = context.getScheduler().getSchedulerName();
                Objects.requireNonNull(STARTED.get(name)).countDown();
                Objects.requireNonNull(RELEASE.get(name)).await(WAIT.toSeconds(), TimeUnit.SECONDS);
            } catch (SchedulerException e) {
                throw new IllegalStateException(e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @AfterEach
    void stopNodes() {
        RELEASE.getOrDefault(cluster, new CountDownLatch(0)).countDown();
        nodes.forEach(ConfigurableApplicationContext::close);
        for (String table : List.of(
                "qrtz_fired_triggers",
                "qrtz_simple_triggers",
                "qrtz_cron_triggers",
                "qrtz_simprop_triggers",
                "qrtz_blob_triggers",
                "qrtz_triggers",
                "qrtz_job_details",
                "qrtz_paused_trigger_grps",
                "qrtz_calendars",
                "qrtz_locks",
                "qrtz_scheduler_state")) {
            jdbc.update("delete from " + table + " where sched_name = ?", cluster);
        }
        RUNS.removeIf(run -> run.cluster().equals(cluster));
    }

    /**
     * Tekrarlayan iş iki düğümlü cluster'da her turda bir kez çalışır. İki düğüm de kendini
     * {@code qrtz_scheduler_state}'e yazmıştır: birbirini tanıyan iki düğüm.
     */
    @Test
    void aRecurringJobRunsOncePerRound() throws Exception {
        Scheduler first = scheduler(node());
        node();
        JobDetail job = ScheduledJobs.recurringJob(RecordingJob.class, "tick");
        first.scheduleJob(job, ScheduledJobs.every(job, Duration.ofMillis(200)));

        List<Run> runs = awaitRuns(run -> run.trigger().equals("tick"), 10);
        first.deleteJob(job.getKey());

        Map<Instant, Long> perRound =
                runs.stream().collect(Collectors.groupingBy(Run::scheduledFireTime, Collectors.counting()));
        assertThat(perRound)
                .as("her tur bir kez")
                .allSatisfy(
                        (round, count) -> assertThat(count).as("%s turu", round).isEqualTo(1));
        assertThat(jdbc.queryForObject(
                        "select count(*) from qrtz_scheduler_state where sched_name = ?", Integer.class, cluster))
                .as("cluster'daki düğümler")
                .isEqualTo(2);
    }

    /**
     * Tek seferlik iş planlandıktan sonra düğüm durur; öbür düğüm işi çalıştırır. Duran düğüm tetiği önceden üstlenmişti
     * (zamanı yakın tetikleri alıp bekler); kapanırken bırakır, öbür düğüm onu bir sonraki bakışında ({@code idleWaitTime})
     * görür. Gecikme o yüzden en çok bir bakış aralığı kadardır.
     */
    @Test
    void anotherNodeRunsAOneShotJobWhenItsNodeStops() throws Exception {
        ConfigurableApplicationContext planner = node();
        Scheduler survivor = scheduler(node());
        JobKey job = JobKey.jobKey("expiry", "test");
        Instant at = Instant.now().plusSeconds(3);
        scheduler(planner).addJob(ScheduledJobs.onDemandJob(RecordingJob.class, job), false);
        scheduler(planner).scheduleJob(ScheduledJobs.once(job, TriggerKey.triggerKey("entity-1", "test"), at));

        planner.close();
        Run run = awaitRuns(r -> r.trigger().equals("entity-1"), 1).getFirst();

        assertThat(run.instance()).isEqualTo(survivor.getSchedulerInstanceId());
        assertThat(Duration.between(at, run.fireTime())).as("gecikme").isLessThan(Duration.ofSeconds(3));
    }

    /**
     * İş çalışırken düğüm ölür ("yaşıyorum" yazmayı bırakır, iş yarım kalır). Öbür düğüm onun yazmadığını fark eder ve
     * yarım işi kendisi yeniden çalıştırır ({@code requestsRecovery}): Quartz "en az bir kez".
     */
    @Test
    void anotherNodeRecoversTheJobOfANodeThatDied() throws Exception {
        STARTED.put(cluster, new CountDownLatch(1));
        RELEASE.put(cluster, new CountDownLatch(1));
        Scheduler dying = scheduler(node());
        JobKey job = JobKey.jobKey("expiry", "test");
        dying.addJob(ScheduledJobs.onDemandJob(BlockingJob.class, job), false);
        dying.scheduleJob(ScheduledJobs.once(job, TriggerKey.triggerKey("entity-2", "test"), Instant.now()));
        assertThat(Objects.requireNonNull(STARTED.get(cluster)).await(WAIT.toSeconds(), TimeUnit.SECONDS))
                .as("iş ilk düğümde başladı")
                .isTrue();
        Scheduler survivor = scheduler(node());

        // Yaşayan düğümün işi kurtarılmaz: cluster olmayan bir JobStore açılırken tablodaki her çalışan işi "yarım
        // kalmış" sayar ve hemen yeniden çalıştırır; iş iki kopyada birden çalışırdı. Birkaç "yaşıyorum" aralığı bekle.
        Thread.sleep(LIVENESS_WINDOW.toMillis());
        assertThat(RUNS.stream().filter(run -> run.cluster().equals(cluster)).filter(Run::recovering))
                .as("yaşayan düğümün işi kurtarılmadı")
                .isEmpty();

        // Ölüm: zamanlayıcı durur, işi beklemez; satırları (yaşıyorum, çalışan iş) tabloda kalır.
        dying.shutdown(false);

        Run recovered = awaitRuns(Run::recovering, 1).getFirst();
        assertThat(recovered.instance()).isEqualTo(survivor.getSchedulerInstanceId());
        assertThat(recovered.entity()).as("kurtarmada da varlık bilinir").isEqualTo("entity-2");
    }

    /**
     * Servis kapalıyken zamanı geçen işler, servis açılınca misfire kuralıyla: tek seferlik iş hemen çalışır, tekrarlayan
     * işin kaçan turları arka arkaya çalışmaz, sonraki tur beklenir.
     */
    @Test
    void missedTriggersFollowTheirMisfireRules() throws Exception {
        ConfigurableApplicationContext before = node();
        JobKey once = JobKey.jobKey("expiry", "test");
        Instant at = Instant.now().plusMillis(1500);
        scheduler(before).addJob(ScheduledJobs.onDemandJob(RecordingJob.class, once), false);
        scheduler(before).scheduleJob(ScheduledJobs.once(once, TriggerKey.triggerKey("entity-3", "test"), at));
        JobDetail tick = ScheduledJobs.recurringJob(RecordingJob.class, "tick");
        scheduler(before).scheduleJob(tick, ScheduledJobs.every(tick, Duration.ofMillis(200)));
        before.close();
        RUNS.removeIf(run -> run.cluster().equals(cluster));

        // Servis kapalı: tek seferlik tetiğin zamanı ve tekrarlayanın ~15 turu geçer (misfire eşiği 1 sn).
        Thread.sleep(3500);
        Instant restarted = Instant.now();
        scheduler(node());

        Run late = awaitRuns(run -> run.trigger().equals("entity-3"), 1).getFirst();
        assertThat(late.fireTime()).as("açılınca hemen").isBetween(restarted, restarted.plusSeconds(5));
        List<Run> ticks = awaitRuns(run -> run.trigger().equals("tick"), 3);
        assertThat(ticks)
                .as("kaçan turlar çalışmadı")
                .allSatisfy(run -> assertThat(run.scheduledFireTime()).isAfterOrEqualTo(restarted.minusMillis(200)));
    }

    private ConfigurableApplicationContext node() throws SchedulerException {
        Map<String, Object> properties = new HashMap<>();
        properties.put("reservation.persistence.schema", schema);
        properties.put("spring.datasource.url", ReservationPostgres.jdbcUrl());
        properties.put("spring.datasource.password", ReservationPostgres.password(schema));
        properties.put("spring.datasource.hikari.maximum-pool-size", 6);
        properties.put("spring.datasource.hikari.minimum-idle", 1);
        properties.put("spring.quartz.scheduler-name", cluster);
        properties.put("spring.quartz.properties.org.quartz.jobStore.clusterCheckinInterval", 500);
        properties.put("spring.quartz.properties.org.quartz.jobStore.misfireThreshold", 1000);
        // Boştaki düğüm tetik tablosuna en geç bu kadar sonra yeniden bakar (varsayılan 30 sn). Başka düğümün bıraktığı
        // tetiği o zaman görür: testte 1 sn, yoksa "öbür düğüm çalıştırır" testi 30 sn beklerdi.
        properties.put("spring.quartz.properties.org.quartz.scheduler.idleWaitTime", 1000);
        properties.put("spring.quartz.wait-for-jobs-to-complete-on-shutdown", false);
        properties.put("spring.main.banner-mode", "off");
        // En önce gelen kaynak: builder.properties() en sona eklenir ve platformun varsayılanları (yerel veritabanının
        // adresi, şemanın adındaki zamanlayıcı) onu ezer; düğüm testin container'ına değil yerel Postgres'e bağlanırdı.
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("quartzClusterNode", properties));
        ConfigurableApplicationContext node = new SpringApplicationBuilder(QuartzClusterNode.class)
                .web(WebApplicationType.NONE)
                .environment(environment)
                .run();
        nodes.add(node);
        // Düğüm bu testin zamanlayıcısına katılmalı: ayarlar ezilirse yanlış veritabanında, yanlış adla çalışır.
        assertThat(scheduler(node).getSchedulerName()).isEqualTo(cluster);
        return node;
    }

    private static Scheduler scheduler(ConfigurableApplicationContext node) {
        return node.getBean(Scheduler.class);
    }

    private List<Run> awaitRuns(Predicate<Run> matching, int atLeast) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (Instant.now().isBefore(deadline)) {
            List<Run> found = RUNS.stream()
                    .filter(run -> run.cluster().equals(cluster))
                    .filter(matching)
                    .toList();
            if (found.size() >= atLeast) {
                return found;
            }
            Thread.sleep(50);
        }
        throw new AssertionError(atLeast + " çalıştırma beklendi, olan: " + RUNS);
    }
}
