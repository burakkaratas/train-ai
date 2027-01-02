package com.reservation.platform.outbox;

import com.reservation.platform.error.SystemException;
import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.avro.specific.SpecificRecord;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaProducerException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Outbox'ın yayınlayıcısı (ADR-0075): bekleyen olayları yazılış sırasıyla Kafka'ya gönderir. Tek bir sanal thread
 * commit'ten sonra uyandırılır ({@link #wake}), uyandırılmazsa {@code poll-interval}'da bir tarar.
 *
 * <p><b>Tek etkin yayınlayıcı.</b> Her parti bir işlemdir ve önce {@code pg_try_advisory_xact_lock} alır; kilidi alamayan
 * pod o turu atlar. Aynı anda yalnızca bir pod gönderir, satırlar id sırasıyla gider: aynı anahtarın olayları (aynı
 * bölüm) yazıldıkları sırayla. Kilit işlemle biter; pod düşerse bağlantısı kapanır, kilit kendiliğinden bırakılır.
 * Anahtar servisin adından türer: servisler aynı veritabanı sunucusunu paylaşsa da birbirini beklemez.
 *
 * <p><b>Kilit sahibi boşalana kadar sürer.</b> Kilidi tutan, bekleyen kalmayana kadar parti parti gönderir: öbür pod'un
 * o arada yazdıkları da gider. Kilidi alamayan pod {@code poll-interval}'ı değil {@link #LOCK_RETRY} kadar bekleyip bir
 * kez yeniden dener: olayını tutanın son sorgusundan sonra commit ettiyse kendisi gönderir. Yine meşgulse dönmez; o
 * anki sahibin son sorgusu olayını görür. Böyle olmasaydı iki pod'lu serviste olayların
 * bir kısmı tarama aralığı kadar (1 s) beklerdi (step-10 ölçümü: yayın gecikmesinin p95'i 720 ms).
 *
 * <p><b>En az bir kez.</b> Satır Kafka onayından sonra işaretlenir. Onaydan sonra, işaretten önce düşen pod'un olayları
 * yeniden gider; tüketici tekrarı ayırır. Kafka'ya ulaşılamazsa (bağlantı, zaman aşımı, devre açık) satır bekler, tur
 * biter. Gönderilemeyecek olay (yük okunamadı, kayıt servisi şemayı reddetti) kenara konur ({@code failed_at}):
 * arkasındakiler onu beklemez.
 */
public final class OutboxRelay implements SmartLifecycle {

    static final String THREAD = "outbox-relay";

    static final int ERROR_LENGTH = 512;

    /** Kilit başkasındaysa bir kez yeniden deneme aralığı: tutanın turu genellikle bundan kısa sürer. */
    static final Duration LOCK_RETRY = Duration.ofMillis(50);

    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);

    private static final TextMapGetter<Pending> GETTER = new TextMapGetter<>() {
        @Override
        public @Nullable String get(@Nullable Pending carrier, String key) {
            return carrier != null && JdbcOutbox.TRACE_PARENT.equals(key) ? carrier.traceParent() : null;
        }
    };

    private final JdbcClient jdbc;
    private final TransactionOperations transactions;
    private final KafkaTemplate<Object, Object> kafka;
    private final KafkaPublishCircuit circuit;
    private final TextMapPropagator propagator;
    private final OutboxProperties properties;
    private final OutboxMetrics metrics;
    private final long lockKey;
    private final Semaphore wakeUp = new Semaphore(0);
    private volatile @Nullable Thread worker;
    private volatile boolean lockBusy;

    OutboxRelay(
            JdbcClient jdbc,
            TransactionOperations transactions,
            KafkaTemplate<Object, Object> kafka,
            KafkaPublishCircuit circuit,
            TextMapPropagator propagator,
            OutboxProperties properties,
            OutboxMetrics metrics,
            String service) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.kafka = kafka;
        this.circuit = circuit;
        this.propagator = propagator;
        this.properties = properties;
        this.metrics = metrics;
        this.lockKey = lockKey(service);
    }

    /** Servisin kilit anahtarı: adının özeti (UUID v3'ün yüksek 64 biti). */
    static long lockKey(String service) {
        return UUID.nameUUIDFromBytes(("outbox:" + service).getBytes(StandardCharsets.UTF_8))
                .getMostSignificantBits();
    }

    /** Commit'ten sonra: yayınlayıcı beklemeyi bırakır. Uyuyorsa bir kez uyanır; çalışıyorsa turu bitince yeniden bakar. */
    public void wake() {
        if (wakeUp.availablePermits() == 0) {
            wakeUp.release();
        }
    }

    /**
     * Thread önce alana yazılır, sonra başlar: sanal thread atamadan önce koşarsa {@code worker == self} tutmaz, döngü
     * hiç başlamaz ve yayınlayıcı sessizce durur.
     */
    @Override
    public void start() {
        Thread thread = Thread.ofVirtual().name(THREAD).unstarted(this::run);
        worker = thread;
        thread.start();
    }

    /** Son tur kilidi başkasında mı buldu (testler yeniden denemeyi bununla bekler). */
    boolean lockBusy() {
        return lockBusy;
    }

    @Override
    public void stop() {
        Thread running = worker;
        worker = null;
        if (running == null) {
            return;
        }
        running.interrupt();
        try {
            running.join(properties.sendTimeout());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return worker != null;
    }

    private void run() {
        Thread self = Thread.currentThread();
        boolean retried = false;
        while (worker == self) {
            try {
                relayPending();
            } catch (RuntimeException failure) {
                // Veritabanına ulaşılamadı ya da beklenmeyen hata: tur biter, satırlar yerinde; sonraki tur yeniden
                // dener.
                LogEvents.event(LOG.atWarn(), "outbox.relay", EventOutcome.FAILURE)
                        .setCause(failure)
                        .log("Outbox relay round failed, retried");
            }
            try {
                // Kilit meşgulse bir kez kısa yeniden deneme. Yine meşgulse beklemeye gerek yok: kilidi şimdi tutan,
                // bekleyen kalmayana kadar sürer ve son sorgusu bu pod'un commit ettiklerini görür.
                boolean retry = lockBusy && !retried;
                retried = retry;
                Duration wait = retry ? LOCK_RETRY : properties.pollInterval();
                wakeUp.tryAcquire(wait.toMillis(), TimeUnit.MILLISECONDS);
                wakeUp.drainPermits();
            } catch (InterruptedException interrupted) {
                // stop(): kesme işareti thread biterken de görünür kalsın.
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /**
     * Bekleyenleri parti parti gönderir: bekleyen kalmayana, kilit başkasına geçene ya da Kafka'ya ulaşılamayana kadar.
     *
     * Yayınlayıcının thread'i bunu çağırır; testler doğrudan da çağırır (başka bir pod gibi).
     *
     * @return gönderilen olay sayısı
     */
    public int relayPending() {
        int total = 0;
        Round round;
        do {
            round = Objects.requireNonNull(transactions.execute(_ -> relayBatch()));
            total += round.sent();
        } while (round.again());
        lockBusy = !round.locked();
        return total;
    }

    private Round relayBatch() {
        boolean locked = Boolean.TRUE.equals(jdbc.sql("select pg_try_advisory_xact_lock(:key)")
                .param("key", lockKey)
                .query(Boolean.class)
                .single());
        if (!locked) {
            return Round.SKIPPED;
        }
        List<Pending> pending = jdbc.sql("""
                        select id, event_id, topic, message_key, event_type, payload, trace_parent
                          from outbox_event
                         where sent_at is null and failed_at is null
                         order by id
                         limit :limit""")
                .param("limit", properties.batchSize())
                .query(OutboxRelay::pending)
                .list();
        // Hepsi sırayla gönderilir, sonra onaylar beklenir: üretici aynı bölümün kayıtlarını verildiği sırayla yazar.
        List<CompletableFuture<?>> sending = new ArrayList<>(pending.size());
        for (Pending row : pending) {
            sending.add(send(row));
        }
        long deadline = System.nanoTime() + properties.sendTimeout().toNanos();
        List<Long> sent = new ArrayList<>();
        boolean unreachable = false;
        for (int i = 0; i < pending.size(); i++) {
            Pending row = pending.get(i);
            SystemException unreadable = row.unreadable();
            if (unreadable != null) {
                // Yük okunamadı, gönderilmedi. Nedeni G/Ç (EOFException) olabilir: ulaşılamazlık sanılıp beklemesin.
                setAside(row, unreadable);
                continue;
            }
            Throwable failure = await(sending.get(i), deadline);
            if (failure == null) {
                sent.add(row.id());
            } else if (isUnreachable(failure)) {
                unreachable = true;
            } else {
                setAside(row, failure);
            }
        }
        if (!sent.isEmpty()) {
            jdbc.sql("update outbox_event set sent_at = now() where id in (:ids)")
                    .param("ids", sent)
                    .update();
            metrics.sent(sent.size());
        }
        if (unreachable) {
            LogEvents.event(LOG.atWarn(), "outbox.relay", EventOutcome.FAILURE)
                    .addKeyValue("outbox.pending", pending.size() - sent.size())
                    .log("Outbox events wait, Kafka is unreachable");
        }
        return new Round(true, pending.size(), sent.size(), unreachable);
    }

    private CompletableFuture<?> send(Pending row) {
        if (row.unreadable() != null) {
            return CompletableFuture.completedFuture(null);
        }
        // Olayı yazan isteğin izinde: üreticinin span'i onun çocuğu, tüketicinin izi istekten kopmaz.
        Context parent = row.traceParent() == null ? Context.root() : propagator.extract(Context.root(), row, GETTER);
        try (Scope _ = parent.makeCurrent()) {
            return circuit.send(() -> kafka.send(row.topic(), row.key(), row.event()));
        }
    }

    /** Onayın sonucu: başarıysa boş. Süre dolduysa ya da bekleyiş kesildiyse ulaşılamaz sayılır, satır bekler. */
    private static @Nullable Throwable await(CompletableFuture<?> sending, long deadline) {
        try {
            sending.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            return null;
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause() == null ? failed : failed.getCause();
            // KafkaTemplate'in sarmalayıcısı ("Failed to send") nedeni söylemez; kenara konan satırın hatası nedeni
            // yazsın.
            return cause instanceof KafkaProducerException wrapper && wrapper.getCause() != null
                    ? wrapper.getCause()
                    : cause;
        } catch (TimeoutException late) {
            return late;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return interrupted;
        }
    }

    static boolean isUnreachable(Throwable failure) {
        return failure instanceof TimeoutException
                || failure instanceof InterruptedException
                || failure instanceof CallNotPermittedException
                || KafkaPublishCircuit.isUnreachable(failure);
    }

    private void setAside(Pending row, Throwable failure) {
        String error = failure.getClass().getName() + ": " + failure.getMessage();
        jdbc.sql("update outbox_event set failed_at = now(), error = :error where id = :id")
                .param("error", error.length() > ERROR_LENGTH ? error.substring(0, ERROR_LENGTH) : error)
                .param("id", row.id())
                .update();
        metrics.failed();
        LogEvents.event(LOG.atError(), "outbox.relay", EventOutcome.FAILURE)
                .addKeyValue("event.id", row.eventId())
                .addKeyValue("messaging.destination.name", row.topic())
                .setCause(failure)
                .log("Outbox event set aside, it cannot be sent");
    }

    /** Satır ve yükü. Silme satırında ikisi de boş; yük okunamazsa hata dolu (gönderilmez, kenara konur). */
    private static Pending pending(ResultSet rows, int index) throws SQLException {
        SpecificRecord event = null;
        SystemException unreadable = null;
        try {
            String type = Objects.requireNonNull(rows.getString("event_type"));
            if (!Outbox.TOMBSTONE.equals(type)) {
                event = AvroPayloads.decode(type, Objects.requireNonNull(rows.getBytes("payload")));
            }
        } catch (SystemException failure) {
            unreadable = failure;
        }
        return new Pending(
                rows.getLong("id"),
                rows.getObject("event_id", UUID.class),
                Objects.requireNonNull(rows.getString("topic")),
                Objects.requireNonNull(rows.getString("message_key")),
                event,
                unreadable,
                rows.getString("trace_parent"));
    }

    /** Bekleyen satır: olay, okunamamasının nedeni ya da ikisi de boşsa silme (tombstone). */
    record Pending(
            long id,
            UUID eventId,
            String topic,
            String key,
            @Nullable SpecificRecord event,
            @Nullable SystemException unreadable,
            @Nullable String traceParent) {}

    /** Bir partinin sonucu; kilidi alamayan parti hiçbir satıra dokunmaz. */
    record Round(boolean locked, int read, int sent, boolean unreachable) {

        static final Round SKIPPED = new Round(false, 0, 0, false);

        /**
         * Parti boş değildi ve Kafka yanıt verdi: arkasında bekleyen ya da tur sürerken yazılan olabilir. Kenara konan
         * satır yeniden okunmaz; bekleyen kalmayınca parti boş gelir ve tur biter.
         */
        boolean again() {
            return read > 0 && !unreachable;
        }
    }
}
