package com.reservation.platform.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.mock;

import com.reservation.events.outbox.OutboxTestEvent;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.messaging.AvroEventTrust;
import com.reservation.platform.messaging.KafkaPublishCircuit;
import com.reservation.platform.resilience.CircuitBreakerSettings;
import com.reservation.platform.resilience.ReservationCircuitBreakers;
import com.reservation.platform.test.ReservationPostgres;
import com.reservation.platform.tracing.TraceMdcContextStorageInstaller;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceId;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator;
import io.opentelemetry.context.Scope;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.producer.Callback;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.clients.producer.Partitioner;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.Cluster;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.TimeoutException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.ds.PGSimpleDataSource;
import org.quartz.JobExecutionContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Outbox'ın kendi kuralları (ADR-0075) gerçek PostgreSQL'de, Spring bağlamı ve Kafka olmadan. Tabloyu platformun
 * migration dosyası şemanın sahibiyle açar, olaylar uygulamanın rolüyle yazılır. Kafka'nın yerine {@link MockProducer}:
 * onayı, zaman aşımını ve reddi test verir; sıra, kenara koyma ve kilit kesin denetlenir. Gerçek Kafka ve kayıt
 * servisiyle uçtan uca davranışı (durdurulan broker, eşzamanlı yayınlayıcılar) servislerin {@code OutboxIT}'si denetler
 * ({@code AbstractOutboxIT}).
 */
class OutboxRelayIT {

    private static final String SCHEMA = "inventory";

    private static final String MIGRATION =
            "/com/reservation/platform/persistence/migration/V4__create_outbox_event.sql";

    private static final String TOPIC = "outbox.events";

    private static final String SERVICE = "outbox-it";

    /** Tarama yok (1 saat): her tur testin çağrısıyla ya da uyandırmayla. Onay için yarım saniye. */
    private static final OutboxProperties PROPERTIES = new OutboxProperties(
            Duration.ofHours(1), 100, Duration.ofMillis(500), Duration.ofDays(7), Duration.ofHours(1));

    private final PGSimpleDataSource owner = dataSource(SCHEMA + "_owner", ReservationPostgres.ownerPassword(SCHEMA));
    private final PGSimpleDataSource app = dataSource(SCHEMA, ReservationPostgres.password(SCHEMA));
    private final JdbcClient jdbc = JdbcClient.create(app);
    private final TransactionTemplate transactions = new TransactionTemplate(new DataSourceTransactionManager(app));
    private final InMemoryMetricReader reader = InMemoryMetricReader.create();
    private final OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();
    private final OutboxMetrics metrics = new OutboxMetrics(openTelemetry, jdbc);
    private final AtomicInteger wakes = new AtomicInteger();
    private final Outbox outbox = new JdbcOutbox(jdbc, W3CTraceContextPropagator.getInstance(), wakes::incrementAndGet);
    private volatile Broker broker = new Broker(true);

    /**
     * Spring'siz test, uygulamanın açılışta yaptığını kendi yapar: Avro olay sınıflarını servisteki gibi yalnızca olay
     * paketinden yükler ve iz kimliğini MDC'ye taşıyan saklayıcıyı takar. Saklayıcı JVM'de bağlamın ilk kullanımından önce takılmalı; bu sınıf önce koşup
     * {@code makeCurrent} çağırırsa aynı JVM'deki Spring testlerinin loglarında {@code trace.id} kalmaz (step-10 kır ve
     * gör 13).
     */
    @BeforeAll
    static void installWhatTheApplicationInstalls() {
        AvroEventTrust.install();
        TraceMdcContextStorageInstaller.install();
    }

    @BeforeEach
    void createTheTable() throws SQLException, IOException {
        try (InputStream migration = Objects.requireNonNull(getClass().getResourceAsStream(MIGRATION))) {
            execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @AfterEach
    void dropTheTable() throws SQLException {
        metrics.destroy();
        openTelemetry.close();
        execute("drop table outbox_event");
    }

    @Test
    void aCommittedEventIsWrittenAndTheRelayIsWokenAfterTheCommit() {
        UUID eventId = UUID.randomUUID();

        transactions.executeWithoutResult(_ -> {
            outbox.add(TOPIC, "k-a", new OutboxTestEvent(eventId.toString(), "a"));
            assertThat(wakes).hasValue(0);
        });

        assertThat(wakes).hasValue(1);
        assertThat(jdbc.sql("select event_id, topic, message_key, event_type from outbox_event")
                        .query()
                        .singleRow())
                .containsEntry("event_id", eventId)
                .containsEntry("topic", TOPIC)
                .containsEntry("message_key", "k-a")
                .containsEntry("event_type", OutboxTestEvent.class.getName());
        assertThat(states()).containsExactly("pending");
    }

    @Test
    void aRolledBackEventIsNeitherWrittenNorAnnounced() {
        transactions.executeWithoutResult(status -> {
            outbox.add(TOPIC, "k-a", event("a"));
            status.setRollbackOnly();
        });

        assertThat(states()).isEmpty();
        assertThat(wakes).hasValue(0);
    }

    @Test
    void anEventOutsideATransactionIsRejected() {
        assertThatThrownBy(() -> outbox.add(TOPIC, "k-a", event("a")))
                .isInstanceOfSatisfying(
                        SystemException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.OUTBOX_WITHOUT_TRANSACTION));
        assertThat(states()).isEmpty();
    }

    /** Kimliği olmayan olay yazılmaz: tüketici tekrarlanan teslimi kimlikle ayırır. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "not-a-uuid")
    void anEventWithoutAUsableIdIsRejected(@Nullable String eventId) {
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        _ -> outbox.add(TOPIC, "k-a", new OutboxTestEvent(eventId, "a"))))
                .isInstanceOfSatisfying(
                        SystemException.class,
                        failed -> assertThat(failed.code()).isEqualTo(PlatformErrorCodes.OUTBOX_EVENT_UNREADABLE));
        assertThat(states()).isEmpty();
    }

    @Test
    void pendingEventsAreSentInTheOrderTheyWereWrittenAndOnlyOnce() {
        write("a", "b", "c");
        OutboxRelay relay = relay(PROPERTIES);

        assertThat(relay.relayPending()).isEqualTo(3);
        assertThat(relay.relayPending()).isZero();

        assertThat(broker.history())
                .extracting(ProducerRecord::topic, ProducerRecord::key, sent -> name(sent))
                .containsExactly(tuple(TOPIC, "k-a", "a"), tuple(TOPIC, "k-b", "b"), tuple(TOPIC, "k-c", "c"));
        assertThat(states()).containsOnly("sent");
        assertThat(events("sent")).isEqualTo(3);
    }

    /** Dolu partinin arkasında bekleyen olabilir: tur, parti dolmayana kadar sürer. */
    @Test
    void aFullBatchIsFollowedByTheNextOne() {
        write("a", "b", "c", "d", "e");

        assertThat(relay(withBatchSize(2)).relayPending()).isEqualTo(5);

        assertThat(broker.history()).extracting(OutboxRelayIT::name).containsExactly("a", "b", "c", "d", "e");
    }

    /** Kafka yanıt vermezken parti dolu olsa da tur biter: yayınlayıcı arkasındakileri de denemeye kalkmaz. */
    @Test
    void eventsWaitWhileKafkaDoesNotAnswerAndFollowWhenItDoes() {
        broker = new Broker(false);
        write("a", "b");
        OutboxRelay relay = relay(withBatchSize(1));

        assertThat(relay.relayPending()).isZero();
        assertThat(broker.history()).extracting(OutboxRelayIT::name).containsExactly("a");
        assertThat(states()).containsOnly("pending");

        broker = new Broker(true);
        assertThat(relay.relayPending()).isEqualTo(2);
        assertThat(broker.history()).extracting(OutboxRelayIT::name).containsExactly("a", "b");
        assertThat(states()).containsOnly("sent");
    }

    /** Yeniden denenebilir hata (broker'da topic yok, bağlantı koptu): olay kenara konmaz, bekler. */
    @Test
    void aRetriableFailureLeavesTheEventPending() throws Exception {
        broker = new Broker(false);
        write("a");

        Future<Integer> round = relayInTheBackground(relay(PROPERTIES), 1);
        broker.errorNext(new TimeoutException("Topic outbox.events not present in metadata"));

        assertThat(round.get(10, TimeUnit.SECONDS)).isZero();
        assertThat(states()).containsExactly("pending");
        assertThat(events("failed")).isZero();
    }

    /** Kafka'nın reddettiği olay (çok büyük, şema reddi) kenara konur: arkasındakiler beklemez. */
    @Test
    void aRejectedEventIsSetAsideAndTheNextOneFollows() throws Exception {
        broker = new Broker(false);
        write("a", "b");

        Future<Integer> round = relayInTheBackground(relay(PROPERTIES), 2);
        broker.errorNext(new RecordTooLargeException("The message is too large: " + "x".repeat(600)));
        broker.completeNext();

        assertThat(round.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(states()).containsExactly("failed", "sent");
        // Hatanın nedeni yazılır, KafkaTemplate'in sarmalayıcısı değil; sütuna sığacak kadarı.
        assertThat(errors())
                .singleElement()
                .asString()
                .startsWith(RecordTooLargeException.class.getName())
                .hasSize(512);
        assertThat(events("failed")).isEqualTo(1);
        assertThat(events("sent")).isEqualTo(1);
    }

    /** Okunamayan satır (bozuk yük, olay paketi dışında ya da bilinmeyen sınıf) gönderilmeden kenara konur. */
    @Test
    void anUnreadableEventIsSetAsideWithoutBeingSent() {
        write("a");
        insertRaw(OutboxTestEvent.class.getName(), new byte[0]);
        insertRaw(String.class.getName(), new byte[] {1});
        insertRaw("com.reservation.events.outbox.Missing", new byte[] {1});
        write("b");

        assertThat(relay(PROPERTIES).relayPending()).isEqualTo(2);

        assertThat(broker.history()).extracting(OutboxRelayIT::name).containsExactly("a", "b");
        assertThat(states()).containsExactly("sent", "failed", "failed", "failed", "sent");
        assertThat(errors())
                .hasSize(3)
                .allSatisfy(error -> assertThat(error).startsWith(SystemException.class.getName()));
        assertThat(events("failed")).isEqualTo(3);
    }

    /** Kilidi başka bir pod tutarken bu yayınlayıcı turu atlar; kilit bırakılınca gönderir. */
    @Test
    void aRelaySkipsWhileAnotherHoldsTheLock() throws SQLException {
        write("a");
        OutboxRelay relay = relay(PROPERTIES);

        try (Connection other = lockedConnection()) {
            assertThat(relay.relayPending()).isZero();
            assertThat(broker.history()).isEmpty();
            other.rollback();
        }

        assertThat(relay.relayPending()).isEqualTo(1);
    }

    /**
     * Kilidi alamayan yayınlayıcı tarama aralığını (burada 1 saat) beklemez: {@link OutboxRelay#LOCK_RETRY} sonra bir kez
     * yeniden dener, kilit o arada bırakıldıysa olayını kendisi gönderir. Kilidi tutan burada bir yayınlayıcı değil (onun
     * son sorgusu olayı görürdü); kilit ilk denemeden sonra, yeniden denemeden önce bırakılır.
     */
    @Test
    void aRelayThatFindsTheLockBusyRetriesOnce() throws Exception {
        write("a");
        OutboxRelay relay = relay(PROPERTIES);
        try (Connection other = lockedConnection()) {
            relay.start();
            // Kilidi relay meşgul bulduktan sonra bırak: yük altında ilk deneme gecikirse kilit boş bulunur ve test
            // yeniden denemeyi hiç sınamadan geçerdi.
            await().pollInterval(Duration.ofMillis(1))
                    .atMost(Duration.ofSeconds(2))
                    .until(relay::lockBusy);
            assertThat(broker.history()).isEmpty();

            other.rollback();

            await().atMost(Duration.ofSeconds(2))
                    .untilAsserted(() -> assertThat(states()).containsExactly("sent"));
        } finally {
            relay.stop();
        }
    }

    /** Yeniden deneme de meşgul bulursa ikinciyi yapmaz, taramayı bekler: kilit sahibi bekleyenleri zaten gönderir. */
    @Test
    void aRelayThatStillFindsTheLockBusyWaitsForTheScan() throws Exception {
        write("a");
        Duration scan = Duration.ofMillis(900);
        OutboxRelay relay = relay(new OutboxProperties(
                scan, 100, PROPERTIES.sendTimeout(), PROPERTIES.retention(), PROPERTIES.purgeInterval()));
        try (Connection other = lockedConnection()) {
            relay.start();
            await().pollInterval(Duration.ofMillis(1))
                    .atMost(Duration.ofSeconds(2))
                    .until(relay::lockBusy);
            Thread.sleep(OutboxRelay.LOCK_RETRY.multipliedBy(3));

            other.rollback();
            long released = System.nanoTime();

            await().pollInterval(Duration.ofMillis(5))
                    .atMost(Duration.ofSeconds(3))
                    .untilAsserted(() -> assertThat(states()).containsExactly("sent"));
            // Yeniden deneme bırakmadan önce bitti; olay bırakıldıktan hemen sonra değil, taramayla (yaklaşık 800 ms
            // sonra) gitti. Her 50 ms'de deneyen bir yayınlayıcı 130 ms içinde gönderdi (step-10 kır ve gör 14).
            assertThat(Duration.ofNanos(System.nanoTime() - released)).isGreaterThan(scan.dividedBy(3));
        } finally {
            relay.stop();
        }
    }

    /** Kilidi başka bir bağlantıda tutar (başka bir pod gibi); bağlantı kapanınca ya da geri alınınca bırakılır. */
    private Connection lockedConnection() throws SQLException {
        Connection other = app.getConnection();
        other.setAutoCommit(false);
        try (PreparedStatement lock = other.prepareStatement("select pg_advisory_xact_lock(?)")) {
            lock.setLong(1, OutboxRelay.lockKey(SERVICE));
            lock.execute();
        }
        return other;
    }

    /** Yayın başka thread'de, sonra olur: üreticinin span'i olayı yazan isteğin izinde. Yalnızca traceparent saklanır. */
    @Test
    void theEventCarriesTheTraceOfTheRequestThatWroteIt() {
        SpanContext request = SpanContext.create(
                "0af7651916cd43dd8448eb211c80319c",
                "b7ad6b7169203331",
                TraceFlags.getSampled(),
                TraceState.builder().put("vendor", "value").build());
        try (Scope _ = Span.wrap(request).makeCurrent()) {
            write("a");
        }
        write("b");

        assertThat(jdbc.sql("select trace_parent from outbox_event order by id")
                        .query(String.class)
                        .list())
                .containsExactly("00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01", null);

        relay(PROPERTIES).relayPending();

        assertThat(broker.traces).containsExactly(request.getTraceId(), TraceId.getInvalid());
    }

    /** Birden çok commit tek uyandırmadır: yayınlayıcı uyanınca hepsini bir turda görür. */
    @Test
    void theRelayThreadSendsWhatACommitAnnounces() {
        OutboxRelay relay = relay(PROPERTIES);
        Outbox announcing = new JdbcOutbox(jdbc, W3CTraceContextPropagator.getInstance(), relay::wake);
        relay.wake();
        relay.wake();
        relay.start();
        try {
            assertThat(relay.isRunning()).isTrue();
            transactions.executeWithoutResult(_ -> announcing.add(TOPIC, "k-a", event("a")));

            await().atMost(Duration.ofSeconds(10))
                    .untilAsserted(() -> assertThat(states()).containsExactly("sent"));
        } finally {
            relay.stop();
        }
        assertThat(relay.isRunning()).isFalse();
        relay.stop();
    }

    /** Kapanış onay beklemeyi keser: olay bekleyende kalır, sonraki açılışta gider (en az bir kez). */
    @Test
    void stoppingTheRelayWhileItWaitsForKafkaLeavesTheEventPending() {
        broker = new Broker(false);
        OutboxRelay relay = relay(new OutboxProperties(
                PROPERTIES.pollInterval(),
                PROPERTIES.batchSize(),
                Duration.ofMinutes(1),
                PROPERTIES.retention(),
                PROPERTIES.purgeInterval()));
        Outbox announcing = new JdbcOutbox(jdbc, W3CTraceContextPropagator.getInstance(), relay::wake);
        relay.start();
        transactions.executeWithoutResult(_ -> announcing.add(TOPIC, "k-a", event("a")));
        await().atMost(Duration.ofSeconds(10)).until(() -> broker.history().size() == 1);
        long start = System.nanoTime();

        relay.stop();

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        assertThat(relay.isRunning()).isFalse();
        assertThat(states()).containsExactly("pending");
    }

    @Test
    void theBacklogIsMeasured() {
        assertThat(pendingGauge()).isZero();
        write("a", "b");
        jdbc.sql("update outbox_event set created_at = now() - interval '1 minute' where message_key = 'k-a'")
                .update();

        assertThat(pendingGauge()).isEqualTo(2);
        assertThat(ageGauge()).isBetween(60.0, 120.0);

        relay(PROPERTIES).relayPending();

        assertThat(pendingGauge()).isZero();
        assertThat(ageGauge()).isZero();
    }

    /** Tabloya ulaşılamazken ölçüm yazılmaz (sıfır da değil): pano boşluğu görür, yanlış "bekleyen yok" görmez. */
    @Test
    void theBacklogIsNotMeasuredWhileTheTableIsUnreachable() throws SQLException {
        write("a");
        execute("alter table outbox_event rename to outbox_event_away");
        try {
            assertThat(metric(OutboxMetrics.PENDING)
                            .map(pending -> pending.getLongGaugeData().getPoints())
                            .orElse(List.of()))
                    .isEmpty();
            assertThat(metric(OutboxMetrics.AGE)
                            .map(age -> age.getDoubleGaugeData().getPoints())
                            .orElse(List.of()))
                    .isEmpty();
        } finally {
            execute("alter table outbox_event_away rename to outbox_event");
        }
        assertThat(pendingGauge()).isEqualTo(1);
    }

    /** Gönderilmiş ve saklama süresi dolmuş satırlar silinir, parti parti; bekleyen ve kenara konan kalır. */
    @Test
    void sentEventsArePurgedAfterTheirRetention() {
        jdbc.sql("""
                        insert into outbox_event (event_id, topic, message_key, event_type, payload, created_at, sent_at)
                        select gen_random_uuid(), 't', 'old', 'x', '\\x00'::bytea, now() - interval '9 days',
                               now() - interval '8 days'
                          from generate_series(1, 1001)""").update();
        jdbc.sql("""
                        insert into outbox_event (event_id, topic, message_key, event_type, payload, sent_at)
                        values (gen_random_uuid(), 't', 'recent', 'x', '\\x00'::bytea, now() - interval '6 days')""").update();
        jdbc.sql("""
                        insert into outbox_event (event_id, topic, message_key, event_type, payload, created_at,
                                                  failed_at, error)
                        values (gen_random_uuid(), 't', 'failed', 'x', '\\x00'::bytea, now() - interval '9 days',
                                now() - interval '8 days', 'rejected')""").update();
        write("a");
        OutboxPurgeJob purge = new OutboxPurgeJob(jdbc, PROPERTIES);

        purge.execute(mock(JobExecutionContext.class));

        assertThat(purge.purge()).isZero();
        assertThat(jdbc.sql("select message_key from outbox_event order by id")
                        .query(String.class)
                        .list())
                .containsExactly("recent", "failed", "k-a");
    }

    /** Silme satırı anahtarı boş değerle gönderir, sırası yazılış sırasıdır; okunamayan yükle karışmaz. */
    @Test
    void aTombstoneIsSentAsAnEmptyValueInOrder() {
        write("a");
        insertRaw(Outbox.TOMBSTONE, new byte[0]);
        insertRaw("com.reservation.events.Unknown", new byte[0]);

        assertThat(relay(PROPERTIES).relayPending()).isEqualTo(2);

        assertThat(broker.history()).extracting(ProducerRecord::key).containsExactly("k-a", "k-raw");
        assertThat(broker.history().getLast().value()).isNull();
        assertThat(states()).containsExactly("sent", "sent", "failed");
    }

    private void write(String... names) {
        for (String name : names) {
            transactions.executeWithoutResult(_ -> outbox.add(TOPIC, "k-" + name, event(name)));
        }
    }

    private void insertRaw(String type, byte[] payload) {
        jdbc.sql("""
                        insert into outbox_event (event_id, topic, message_key, event_type, payload)
                        values (:eventId, :topic, 'k-raw', :type, :payload)""")
                .param("eventId", UUID.randomUUID())
                .param("topic", TOPIC)
                .param("type", type)
                .param("payload", payload)
                .update();
    }

    private OutboxRelay relay(OutboxProperties properties) {
        ProducerFactory<Object, Object> producers = () -> broker;
        return new OutboxRelay(
                jdbc,
                transactions,
                new KafkaTemplate<>(producers),
                new KafkaPublishCircuit(
                        ReservationCircuitBreakers.noop(),
                        new CircuitBreakerSettings(4, 4, 50, Duration.ofMinutes(1), 1)),
                W3CTraceContextPropagator.getInstance(),
                properties,
                metrics,
                SERVICE);
    }

    private static OutboxProperties withBatchSize(int batchSize) {
        return new OutboxProperties(
                PROPERTIES.pollInterval(),
                batchSize,
                PROPERTIES.sendTimeout(),
                PROPERTIES.retention(),
                PROPERTIES.purgeInterval());
    }

    /** Turu başka thread'de başlatır, {@code sends} kayıt üreticiye varınca döner: onayı test verir. */
    private Future<Integer> relayInTheBackground(OutboxRelay relay, int sends) {
        FutureTask<Integer> round = new FutureTask<>(relay::relayPending);
        Thread.ofVirtual().start(round);
        await().atMost(Duration.ofSeconds(10)).until(() -> broker.history().size() == sends);
        return round;
    }

    private List<@Nullable String> states() {
        return jdbc.sql("""
                        select case when sent_at is not null then 'sent'
                                    when failed_at is not null then 'failed'
                                    else 'pending' end
                          from outbox_event
                         order by id""").query(String.class).list();
    }

    private List<@Nullable String> errors() {
        return jdbc.sql("select error from outbox_event where error is not null order by id")
                .query(String.class)
                .list();
    }

    private long events(String outcome) {
        return metric(OutboxMetrics.EVENTS)
                .map(sum -> sum.getLongSumData().getPoints().stream()
                        .filter(point -> outcome.equals(point.getAttributes().get(OutboxMetrics.OUTCOME)))
                        .mapToLong(point -> point.getValue())
                        .sum())
                .orElse(0L);
    }

    private long pendingGauge() {
        return metric(OutboxMetrics.PENDING)
                .orElseThrow()
                .getLongGaugeData()
                .getPoints()
                .iterator()
                .next()
                .getValue();
    }

    private double ageGauge() {
        return metric(OutboxMetrics.AGE)
                .orElseThrow()
                .getDoubleGaugeData()
                .getPoints()
                .iterator()
                .next()
                .getValue();
    }

    private Optional<MetricData> metric(String name) {
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(name))
                .findFirst();
    }

    private static OutboxTestEvent event(String name) {
        return new OutboxTestEvent(UUID.randomUUID().toString(), name);
    }

    private static String name(ProducerRecord<Object, Object> sent) {
        return ((OutboxTestEvent) Objects.requireNonNull(sent.value())).name();
    }

    private static PGSimpleDataSource dataSource(String user, String password) {
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setURL(ReservationPostgres.jdbcUrl());
        dataSource.setUser(user);
        dataSource.setPassword(password);
        return dataSource;
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = owner.getConnection();
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    /**
     * Kafka'nın yerine: onayı ya da hatayı test verir ({@code autoComplete} kapalıysa), gönderimdeki izi kaydeder.
     * KafkaTemplate her gönderimden sonra üreticiyi kapatır (fabrikanın üreticisi kapanmaz); burada da kapanmaz.
     */
    private static final class Broker extends MockProducer<Object, Object> {

        final List<String> traces = new CopyOnWriteArrayList<>();

        Broker(boolean autoComplete) {
            super(
                    autoComplete,
                    new FirstPartition(),
                    (topic, key) -> String.valueOf(key).getBytes(StandardCharsets.UTF_8),
                    (topic, value) -> value == null ? null : AvroPayloads.encode((SpecificRecord) value));
        }

        @Override
        public synchronized Future<RecordMetadata> send(ProducerRecord<Object, Object> record, Callback callback) {
            traces.add(Span.current().getSpanContext().getTraceId());
            return super.send(record, callback);
        }

        @Override
        public void close() {}

        @Override
        public void close(Duration timeout) {}
    }

    /** Tek bölüm: sıra testleri bölüm seçimine bağlı kalmasın. */
    private static final class FirstPartition implements Partitioner {

        @Override
        public int partition(
                String topic, Object key, byte[] keyBytes, Object value, byte[] valueBytes, Cluster cluster) {
            return 0;
        }

        @Override
        public void close() {}

        @Override
        public void configure(Map<String, ?> configs) {}
    }
}
