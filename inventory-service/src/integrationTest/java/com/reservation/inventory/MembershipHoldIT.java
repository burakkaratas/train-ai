package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.events.membership.MembershipStatus;
import com.reservation.inventory.application.port.in.EventCommands;
import com.reservation.inventory.application.port.in.EventCommands.CreateEventCommand;
import com.reservation.inventory.application.port.in.EventQueries;
import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.application.port.in.ResourceCommands;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.RangeHold;
import com.reservation.inventory.domain.RentalTerms;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SectionPrice;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotRow;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.messaging.ReservationTopics;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Üyeliğin rezervasyona etkisi (ADR-0105), gerçek Kafka, PostgreSQL ve Redis ile: üyelik {@code membership.events}'ten
 * gelir, üç ayırma türü aynı avantajı uygular. Her test kendi müşterisi ve sağlayıcısıyla: kota onlara göre sayılır.
 */
@SpringBootTest(properties = "inventory.hold.max-open=2")
@Import(MembershipHoldIT.Topics.class)
class MembershipHoldIT {

    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final SectionCode A = new SectionCode("A");
    private static final SectionCode SAHA = new SectionCode("SAHA");

    /** Topic'i sahibi (membership-service) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {

        @Bean
        NewTopic membershipEventsForTest() {
            return ReservationTopics.compacted("membership.events");
        }
    }

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    EventCommands events;

    @Autowired
    EventQueries queries;

    @Autowired
    ResourceCommands resources;

    @Autowired
    SlotHoldCommands slots;

    @Autowired
    QuantityHoldCommands quantities;

    @Autowired
    RangeHoldCommands ranges;

    @Autowired
    JdbcTemplate database;

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @Autowired
    ConsumerFactory<?, ?> consumers;

    final Requester provider = Requester.user(UUID.randomUUID());
    final Requester customer = Requester.user(UUID.randomUUID());
    final UUID membership = UUID.randomUUID();
    final Instant start = Instant.now().plus(Duration.ofDays(5)).truncatedTo(ChronoUnit.DAYS);
    final TimeRange afternoon = new TimeRange(start.plus(Duration.ofHours(14)), start.plus(Duration.ofHours(16)));

    EventId event;
    ResourceId room;

    @BeforeEach
    void catalog() {
        event = published(null);
        room = room(null);
    }

    /**
     * Üyelik tutma ile onay arasında bitiyor, bitiş olayı gelmeden: tutulan, teklif edilen ve satılan tutar aynı; yeni
     * tutma liste fiyatıyla.
     */
    @Test
    void theHeldPriceIsSoldEvenIfTheMembershipEndsInBetween() throws Exception {
        publish(1, 10, 0, 5, Duration.ofDays(30));
        List<SlotId> two = freeSlots(2);

        SlotHold slot = slots.hold(event, two, customer);
        QuantityHold quantity = quantities.hold(event, SAHA, 3, customer);
        RangeHold range = ranges.hold(room, afternoon, customer);
        endMembership();

        assertThat(slots.quote(event, slot.id(), customer.userId()).price()).isEqualTo(tl("1350"));
        assertThat(slots.confirm(event, slot.id(), customer.userId(), "saga").price())
                .isEqualTo(tl("1350"));
        assertThat(quantities
                        .quote(event, SAHA, quantity.id(), customer.userId())
                        .price())
                .isEqualTo(tl("810"));
        assertThat(quantities
                        .confirm(event, SAHA, quantity.id(), customer.userId(), "saga")
                        .price())
                .isEqualTo(tl("810"));
        assertThat(ranges.quote(room, range.id(), customer.userId()).price()).isEqualTo(tl("720"));
        assertThat(ranges.confirm(room, range.id(), customer.userId(), "saga").price())
                .isEqualTo(tl("720"));
        assertThat(quantities.hold(event, SAHA, 1, customer).price()).isEqualTo(tl("300"));
    }

    /** Sırası bozulan ya da yeniden gelen olay kopyayı geri almaz. */
    @Test
    void anOlderVersionDoesNotReplaceTheCopy() throws Exception {
        publish(5, 20, 0, null, Duration.ofDays(30));
        send(membership, 4, 0, 0, null, Duration.ofDays(30));
        // Aynı anahtar aynı bölüm: işaret üyeliği yazıldıysa 4 de işlenmiştir. Erken biter, öbürünün önüne geçmez.
        UUID marker = UUID.randomUUID();
        send(marker, 1, 0, 0, null, Duration.ofDays(1));
        awaitCopy(marker, 1);

        assertThat(quantities.hold(event, SAHA, 1, customer).price()).isEqualTo(tl("240"));
    }

    /** Sahibinin sildiği üyelik kopyadan gider; silme mesajı DLT'ye düşmez (ADR-0109). */
    @Test
    void aTombstoneRemovesTheCopy() throws Exception {
        publish(1, 20, 0, null, Duration.ofDays(30));

        kafka.send("membership.events", membership.toString(), null).get(10, TimeUnit.SECONDS);
        // Kopyada olmayanın silinmesi de hata değil.
        kafka.send("membership.events", membership.toString(), null).get(10, TimeUnit.SECONDS);
        awaitMarker();

        assertThat(copies()).isZero();
        assertThat(deadLettered(membership, Duration.ofSeconds(3))).isFalse();
    }

    /** Okunamayan olayın değeri de boş görünür: silme sanılmaz, kopya kalır, kayıt DLT'ye gider. */
    @Test
    void anUnreadableEventIsNotATombstone() throws Exception {
        publish(1, 20, 0, null, Duration.ofDays(30));

        ProducerFactory<String, Object> raw = kafka.getProducerFactory()
                .copyWithConfigurationOverride(
                        Map.of(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class));
        try (Producer<String, Object> producer = raw.createProducer()) {
            producer.send(new ProducerRecord<>("membership.events", membership.toString(), new byte[] {0, 1, 2, 3}))
                    .get(10, TimeUnit.SECONDS);
        }
        awaitMarker();

        assertThat(copies()).isOne();
        assertThat(deadLettered(membership, WAIT)).isTrue();
    }

    @Test
    void onlyAMemberHoldsBeforeTheGeneralSaleAndBeyondTheHorizon() throws Exception {
        EventId presale = published(Instant.now().plus(Duration.ofHours(24)));
        ResourceId limited = room(Duration.ofDays(3));

        assertRejected("INV-BUS-0024", () -> quantities.hold(presale, SAHA, 1, customer));
        assertRejected("INV-BUS-0024", () -> slots.hold(presale, freeSlots(presale, 1), customer));
        assertRejected("INV-BUS-0025", () -> ranges.hold(limited, afternoon, customer));

        publish(1, 0, 72, 5, Duration.ofDays(30));
        assertThat(quantities.hold(presale, SAHA, 1, customer).price()).isEqualTo(tl("300"));
        assertThat(slots.hold(presale, freeSlots(presale, 1), customer).slots()).hasSize(1);
        assertThat(ranges.hold(limited, afternoon, customer).range()).isEqualTo(afternoon);
    }

    /** Kota üç türü birlikte sayar; plan yükseltir, bırakılan ve satılan yer geri gelir. */
    @Test
    void theQuotaCountsAllThreeKinds() throws Exception {
        SlotHold slot = slots.hold(event, freeSlots(1), customer);
        QuantityHold quantity = quantities.hold(event, SAHA, 1, customer);
        assertRejected("INV-BUS-0026", () -> ranges.hold(room, afternoon, customer));

        slots.release(event, slot.id(), customer);
        ranges.hold(room, afternoon, customer);
        assertRejected("INV-BUS-0026", () -> quantities.hold(event, SAHA, 1, customer));

        quantities.confirm(event, SAHA, quantity.id(), customer.userId(), "saga");
        quantities.hold(event, SAHA, 1, customer);
        assertRejected("INV-BUS-0026", () -> quantities.hold(event, SAHA, 1, customer));

        publish(1, 0, 0, 3, Duration.ofDays(30));
        quantities.hold(event, SAHA, 1, customer);
        assertRejected("INV-BUS-0026", () -> quantities.hold(event, SAHA, 1, customer));
    }

    /** Sayım ve ayırma tek adımda: aynı anda gelen on istekten yalnızca sınır kadarı tutar. */
    @Test
    void simultaneousHoldsDoNotPassTheQuota() throws Exception {
        List<Callable<Boolean>> requests = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            requests.add(() -> {
                try {
                    quantities.hold(event, SAHA, 1, customer);
                    return true;
                } catch (BusinessException rejected) {
                    assertThat(rejected.code()).isEqualTo("INV-BUS-0026");
                    return false;
                }
            });
        }
        int held = 0;
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<Boolean> result : threads.invokeAll(requests)) {
                held += result.get() ? 1 : 0;
            }
        }
        assertThat(held).isEqualTo(2);
    }

    private static void assertRejected(String code, Callable<?> hold) {
        assertThatThrownBy(hold::call)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        rejected -> assertThat(rejected.code()).isEqualTo(code));
    }

    /** Bitiş olayı yok: yalnızca kopyanın süresi geçer. */
    private void endMembership() {
        assertThat(database.update(
                        "update membership set valid_until = now() - interval '1 second' where id = ?", membership))
                .isOne();
    }

    /** Olayı yayınlar, kopyaya yazılmasını bekler. */
    private void publish(long version, int discount, int hours, @Nullable Integer maxOpenHolds, Duration validFor)
            throws Exception {
        send(membership, version, discount, hours, maxOpenHolds, validFor);
        awaitCopy(membership, version);
    }

    /** Aynı anahtar aynı bölüm: işaret üyeliği yazıldıysa önceki mesajlar da işlenmiştir. */
    private void awaitMarker() throws Exception {
        UUID marker = UUID.randomUUID();
        send(marker, 1, 0, 0, null, Duration.ofDays(1));
        awaitCopy(marker, 1);
    }

    private int copies() {
        return Objects.requireNonNull(
                database.queryForObject("select count(*) from membership where id = ?", Integer.class, membership));
    }

    private boolean deadLettered(UUID key, Duration wait) {
        try (Consumer<?, ?> consumer = consumers.createConsumer("it-" + UUID.randomUUID(), "it", null)) {
            consumer.subscribe(List.of("membership.events.DLT"));
            Instant deadline = Instant.now().plus(wait);
            while (Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> message : consumer.poll(Duration.ofMillis(200))) {
                    if (key.toString().equals(message.key())) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private void awaitCopy(UUID id, long version) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (database.queryForList("select version from membership where id = ?", Long.class, id).stream()
                .noneMatch(copied -> copied == version)) {
            assertThat(Instant.now()).as("membership.events işlenmedi").isBefore(deadline);
            Thread.sleep(50);
        }
    }

    /** Anahtar hep {@link #membership}: bir testin olayları aynı bölümde, sırayla işlenir. */
    private void send(UUID id, long version, int discount, int hours, @Nullable Integer maxOpenHolds, Duration validFor)
            throws Exception {
        MembershipEvent changed = MembershipEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setOccurredAt(Instant.now())
                .setMembershipId(id.toString())
                .setVersion(version)
                .setStatus(MembershipStatus.ACTIVE)
                .setCustomerId(customer.userId().toString())
                .setProviderId(provider.userId().toString())
                .setPlanId(UUID.randomUUID().toString())
                .setPlanVersion(1)
                .setDiscountPercent(discount)
                .setEarlyAccessHours(hours)
                .setMaxOpenHolds(maxOpenHolds)
                .setValidUntil(Instant.now().plus(validFor))
                .setCancelRequested(false)
                .build();
        kafka.send("membership.events", membership.toString(), changed).get(10, TimeUnit.SECONDS);
    }

    /** A: 5 numaralı slot, 750 TRY; SAHA: ayakta 20 yer, 300 TRY. */
    private EventId published(@Nullable Instant saleOpensAt) {
        ResourceId arena = resources
                .define(
                        new DefineResourceCommand(
                                "Arena",
                                List.of(new Section(A, List.of(new SlotRow("1", 5))), Section.standing(SAHA, 20)),
                                Duration.ZERO,
                                null),
                        provider)
                .id();
        EventId id = events.create(
                        new CreateEventCommand(
                                "Konser",
                                arena,
                                start,
                                start.plus(Duration.ofHours(2)),
                                List.of(new SectionPrice(A, tl("750")), new SectionPrice(SAHA, tl("300"))),
                                saleOpensAt),
                        provider)
                .id();
        events.publish(id, ExpectedVersion.any(), provider);
        return id;
    }

    /** Saati 400 TRY, 1-8 saat. */
    private ResourceId room(@Nullable Duration horizon) {
        return resources
                .define(
                        new DefineResourceCommand(
                                "Toplantı odası",
                                List.of(),
                                Duration.ZERO,
                                new RentalTerms(
                                        tl("400"),
                                        Duration.ofMinutes(30),
                                        Duration.ofHours(1),
                                        Duration.ofHours(8),
                                        horizon)),
                        provider)
                .id();
    }

    private List<SlotId> freeSlots(int count) {
        return freeSlots(event, count);
    }

    private List<SlotId> freeSlots(EventId id, int count) {
        return queries.slots(id, A, customer).slots().stream()
                .limit(count)
                .map(slot -> slot.id())
                .toList();
    }

    private static Money tl(String amount) {
        return Money.of(new BigDecimal(amount), "TRY");
    }
}
