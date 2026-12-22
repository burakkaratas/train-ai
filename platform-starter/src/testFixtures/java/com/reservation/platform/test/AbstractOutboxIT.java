package com.reservation.platform.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import com.reservation.platform.outbox.Outbox;
import com.reservation.platform.outbox.OutboxProperties;
import com.reservation.platform.outbox.OutboxPurgeJob;
import com.reservation.platform.outbox.OutboxRelay;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.context.Scope;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import org.apache.avro.Schema;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactional Outbox'ın tutarlılık testleri (ADR-0075), servisin kendi bağlamında: gerçek PostgreSQL, Kafka ve kayıt
 * servisi, servisin olay sınıfı ve topic'i. Servis {@link #topic} ve {@link #event}'i verir.
 *
 * <p>Tarama aralığı bir saat: olay ya commit sonrası uyandırmayla ya da testin açıkça çağırdığı turla gider. Böylece
 * "hemen gitti" ile "taramada gitti" ayrı ayrı görünür.
 */
@SpringBootTest(properties = "reservation.outbox.poll-interval=1h")
public abstract class AbstractOutboxIT {

    private static final Duration ARRIVAL = Duration.ofSeconds(15);

    /** Tekrar gelen kaydı yakalamak için beklenen sayıya ulaşınca okumaya devam edilen süre. */
    private static final Duration DUPLICATES = Duration.ofSeconds(1);

    @Autowired
    protected Outbox outbox;

    @Autowired
    protected OutboxRelay relay;

    @Autowired
    protected OutboxProperties properties;

    @Autowired
    protected KafkaPublishCircuit circuit;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected JdbcClient jdbcClient;

    @Autowired
    protected PlatformTransactionManager transactions;

    @Autowired
    protected ConsumerFactory<String, Object> consumers;

    @Autowired
    protected OpenTelemetry openTelemetry;

    private TransactionTemplate tx;
    private Consumer<String, Object> consumer;

    /** Servisin olaylarının topic'i. */
    protected abstract String topic();

    /** Servisin bir olayı: kimliği ve anahtarı verilen, alanları geçerli. */
    protected abstract SpecificRecord event(UUID eventId, String key);

    @BeforeEach
    void listen() {
        tx = new TransactionTemplate(transactions);
        Properties overrides = new Properties();
        overrides.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        consumer = consumers.createConsumer("outbox-it-" + UUID.randomUUID(), null, null, overrides);
        List<TopicPartition> partitions = consumer.partitionsFor(topic()).stream()
                .map(partition -> new TopicPartition(topic(), partition.partition()))
                .toList();
        consumer.assign(partitions);
        consumer.seekToEnd(partitions);
        partitions.forEach(consumer::position);
    }

    @AfterEach
    void restore() {
        consumer.close();
        circuit.circuitBreaker().reset();
        if (!relay.isRunning()) {
            relay.start();
        }
    }

    @Test
    void anEventIsPublishedRightAfterItsTransactionCommits() {
        String key = key();
        UUID id = UUID.randomUUID();

        tx.executeWithoutResult(_ -> outbox.add(topic(), key, event(id, key)));

        assertThat(eventIds(received(key, 1))).containsExactly(id);
        assertThat(state(id)).isEqualTo("sent");
    }

    @Test
    void aRolledBackEventIsNeverWritten() {
        String key = key();
        UUID id = UUID.randomUUID();

        tx.executeWithoutResult(status -> {
            outbox.add(topic(), key, event(id, key));
            status.setRollbackOnly();
        });

        assertThat(rows(id)).isZero();
    }

    @Test
    void anEventOutsideATransactionIsRejected() {
        String key = key();
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> outbox.add(topic(), key, event(id, key)))
                .isInstanceOf(SystemException.class)
                .hasMessageContaining(PlatformErrorCodes.OUTBOX_WITHOUT_TRANSACTION);
        assertThat(rows(id)).isZero();
    }

    /** Uygulama commit'ten sonra, göndermeden önce düştü: olay tabloda bekler, yeniden başlayan yayınlayıcı gönderir. */
    @Test
    void anEventLeftBehindByAStoppedRelayIsPublishedWhenItStarts() {
        String key = key();
        UUID id = UUID.randomUUID();
        relay.stop();

        tx.executeWithoutResult(_ -> outbox.add(topic(), key, event(id, key)));
        assertThat(state(id)).isEqualTo("pending");
        relay.start();

        assertThat(eventIds(received(key, 1))).containsExactly(id);
        assertThat(state(id)).isEqualTo("sent");
    }

    /**
     * Broker yanıt vermezken işlemler commit edilir, olaylar bekler; broker dönünce yazıldıkları sırayla gider. Gönderim
     * üreticinin {@code delivery.timeout.ms}'iyle düşer, devre hatayı sayar.
     *
     * <p>Tekrar beklenir: dondurulan broker istekleri almış olabilir, çözülünce yazar; yayınlayıcı onay görmediği için
     * yeniden gönderir. En az bir kez teslim budur; her olay gelir, ilk gelişleri yazılış sırasındadır.
     */
    @Test
    void eventsWaitWhileKafkaIsDownAndFollowInOrderWhenItIsBack() {
        String key = key();
        List<UUID> ids = ids(3);
        ReservationKafka.pause();
        try {
            ids.forEach(id -> tx.executeWithoutResult(_ -> outbox.add(topic(), key, event(id, key))));
            waitUntil(
                    Duration.ofSeconds(30),
                    () -> circuit.circuitBreaker().getMetrics().getNumberOfFailedCalls() > 0);
            assertThat(ids).allSatisfy(id -> assertThat(state(id)).isEqualTo("pending"));
        } finally {
            ReservationKafka.unpause();
        }
        circuit.circuitBreaker().reset();
        relay.wake();

        List<UUID> arrived = eventIds(received(key, ids.size()));
        assertThat(arrived.stream().distinct().toList()).containsExactlyElementsOf(ids);
        assertThat(ids).allSatisfy(id -> assertThat(state(id)).isEqualTo("sent"));
    }

    /** Dört pod aynı anda yayınlar: kilidi biri alır, her olay bir kez ve sırayla gider. */
    @Test
    void concurrentRelaysPublishEachEventOnceInOrder() throws Exception {
        String key = key();
        List<UUID> ids = ids(30);
        relay.stop();
        tx.executeWithoutResult(_ -> ids.forEach(id -> outbox.add(topic(), key, event(id, key))));

        int sent = 0;
        try (var pods = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Integer>> rounds = IntStream.range(0, 4)
                    .mapToObj(_ -> pods.submit(relay::relayPending))
                    .toList();
            for (Future<Integer> round : rounds) {
                sent += round.get();
            }
        }

        assertThat(sent).isEqualTo(ids.size());
        assertThat(eventIds(received(key, ids.size()))).containsExactlyElementsOf(ids);
    }

    /** Okunamayan yük kenara konur ({@code failed_at}); arkasındaki olay onu beklemez. */
    @Test
    void anUnreadableEventIsSetAsideAndTheNextOneFollows() {
        String key = key();
        UUID unreadable = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        relay.stop();
        jdbc.update(
                "insert into outbox_event (event_id, topic, message_key, event_type, payload) values (?, ?, ?, ?, ?)",
                unreadable,
                topic(),
                key,
                event(next, key).getClass().getName(),
                new byte[0]);
        tx.executeWithoutResult(_ -> outbox.add(topic(), key, event(next, key)));

        relay.relayPending();

        assertThat(state(unreadable)).isEqualTo("failed");
        assertThat(jdbc.queryForObject("select error from outbox_event where event_id = ?", String.class, unreadable))
                .contains("unreadable");
        assertThat(eventIds(received(key, 1))).containsExactly(next);
    }

    /** Saklama süresi dolan gönderilmiş satır silinir; bekleyen, kenara konan ve yeni gönderilen kalır. */
    @Test
    void sentEventsArePurgedAfterTheirRetention() {
        relay.stop();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime expired = now.minus(properties.retention()).minusDays(1);
        UUID old = row(expired, null);
        UUID recent = row(now, null);
        UUID pending = row(null, null);
        UUID failed = row(null, expired);

        int purged = new OutboxPurgeJob(jdbcClient, properties).purge();

        assertThat(purged).isPositive();
        assertThat(rows(old)).isZero();
        assertThat(List.of(recent, pending, failed))
                .allSatisfy(id -> assertThat(rows(id)).isOne());
    }

    /** Yayın başka bir thread'de, sonra olur; olay yine de onu yazan isteğin izinde gider. */
    @Test
    void theEventCarriesTheTraceOfTheRequestThatWroteIt() {
        String key = key();
        UUID id = UUID.randomUUID();
        Span request =
                openTelemetry.getTracer("outbox-it").spanBuilder("request").startSpan();
        try (Scope _ = request.makeCurrent()) {
            tx.executeWithoutResult(_ -> outbox.add(topic(), key, event(id, key)));
        } finally {
            request.end();
        }
        String traceId = request.getSpanContext().getTraceId();

        assertThat(jdbc.queryForObject("select trace_parent from outbox_event where event_id = ?", String.class, id))
                .contains(traceId);
        Header traceParent = received(key, 1).getFirst().headers().lastHeader("traceparent");
        assertThat(traceParent).isNotNull();
        assertThat(new String(traceParent.value(), StandardCharsets.UTF_8)).contains(traceId);
    }

    /** Koşul sağlanana kadar bekler; süre dolarsa test düşer. */
    private static void waitUntil(Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("%s içinde gerçekleşmedi", timeout).isLessThan(deadline);
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
        }
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private static List<UUID> ids(int count) {
        return IntStream.range(0, count).mapToObj(_ -> UUID.randomUUID()).toList();
    }

    /** Anahtarın kayıtları: beklenen sayıya ulaşınca tekrarlar için kısa bir süre daha okunur. */
    private List<ConsumerRecord<String, Object>> received(String key, int count) {
        List<ConsumerRecord<String, Object>> found = new ArrayList<>();
        long deadline = System.nanoTime() + ARRIVAL.toNanos();
        while (found.size() < count && System.nanoTime() < deadline) {
            poll(key, found);
        }
        long extra = System.nanoTime() + DUPLICATES.toNanos();
        while (System.nanoTime() < extra) {
            poll(key, found);
        }
        return found;
    }

    private void poll(String key, List<ConsumerRecord<String, Object>> found) {
        for (ConsumerRecord<String, Object> record : consumer.poll(Duration.ofMillis(200))) {
            if (key.equals(record.key())) {
                found.add(record);
            }
        }
    }

    private static List<UUID> eventIds(List<ConsumerRecord<String, Object>> records) {
        return records.stream()
                .map(record -> {
                    SpecificRecord event = (SpecificRecord) record.value();
                    Schema.Field field = event.getSchema().getField("eventId");
                    return UUID.fromString(String.valueOf(event.get(field.pos())));
                })
                .toList();
    }

    private String state(UUID id) {
        String state = jdbc.queryForObject("""
                select case when sent_at is not null then 'sent' when failed_at is not null then 'failed'
                            else 'pending' end
                  from outbox_event where event_id = ?""", String.class, id);
        return Objects.requireNonNull(state);
    }

    private int rows(UUID id) {
        Integer count = jdbc.queryForObject("select count(*) from outbox_event where event_id = ?", Integer.class, id);
        return count == null ? 0 : count;
    }

    /** Doğrudan yazılan satır: gönderilmiş, kenara konmuş ya da (ikisi de boşsa) bekleyen. */
    private UUID row(@Nullable OffsetDateTime sentAt, @Nullable OffsetDateTime failedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into outbox_event (event_id, topic, message_key, event_type, payload, sent_at, failed_at, error)
                values (?, ?, ?, 'x', ?, ?, ?, ?)""", id, topic(), key(), new byte[] {0}, sentAt, failedAt, failedAt == null ? null : "test");
        return id;
    }
}
