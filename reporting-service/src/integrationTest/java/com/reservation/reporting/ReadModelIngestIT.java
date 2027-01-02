package com.reservation.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.Recipient;
import com.reservation.events.inventory.CatalogEntry;
import com.reservation.events.inventory.CatalogEntryStatus;
import com.reservation.events.inventory.CatalogEvent;
import com.reservation.events.inventory.CatalogEventType;
import com.reservation.events.inventory.QuantitySold;
import com.reservation.events.inventory.RangeSold;
import com.reservation.events.inventory.ResourceDefinition;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.inventory.SectionCapacity;
import com.reservation.events.inventory.SectionUnits;
import com.reservation.events.inventory.SlotsSold;
import com.reservation.events.membership.MembershipEvent;
import com.reservation.events.membership.MembershipStatus;
import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.events.payment.MembershipPaymentEventType;
import com.reservation.events.payment.PaymentEvent;
import com.reservation.events.payment.PaymentEventType;
import com.reservation.platform.test.ReservationClickHouse;
import com.reservation.platform.test.ReservationKafka;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Predicate;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Okuma modelinin beslenmesi, uçtan uca (ADR-0082, ADR-0083): gerçek Kafka, Apicurio Registry ve ClickHouse.
 * booking'in, payment'ın ve inventory'nin yayınladığı olayları burada test yayınlar (aynı şema, aynı serializer); reporting toplu dinler ve
 * ClickHouse'a yazar. Her test kendi sağlayıcısıyla çalışır: tablolar boşaltılmaz, sayımlar sağlayıcıya göre.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ReadModelIngestIT {

    static final String BOOKINGS = "booking.events";
    static final String PAYMENTS = "payment.events";
    static final String SALES = "inventory.events";
    static final String CATALOG = "inventory.catalog";
    static final String MEMBERSHIPS = "membership.events";
    static final String MEMBERSHIP_PAYMENTS = "membership-payment.events";
    static final Duration PATIENCE = Duration.ofSeconds(60);

    /** Topic'leri üreticileri (booking, payment, inventory) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {
        @Bean
        NewTopic bookingEventsForTest() {
            return TopicBuilder.name(BOOKINGS).partitions(3).build();
        }

        @Bean
        NewTopic paymentEventsForTest() {
            return TopicBuilder.name(PAYMENTS).partitions(3).build();
        }

        @Bean
        NewTopic inventoryEventsForTest() {
            return TopicBuilder.name(SALES).partitions(3).build();
        }

        @Bean
        NewTopic inventoryCatalogForTest() {
            return TopicBuilder.name(CATALOG).partitions(3).build();
        }

        @Bean
        NewTopic membershipEventsForTest() {
            return TopicBuilder.name(MEMBERSHIPS).partitions(3).build();
        }

        @Bean
        NewTopic membershipPaymentEventsForTest() {
            return TopicBuilder.name(MEMBERSHIP_PAYMENTS).partitions(3).build();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        // Donma testinde yazma çabuk düşsün: hata işleyicisinin yeniden denemesi sınansın.
        registry.add("reservation.clickhouse.ingest.write-timeout", () -> "2s");
    }

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @Autowired
    RestTestClient client;

    final UUID provider = UUID.randomUUID();
    final Instant start = Instant.now().truncatedTo(ChronoUnit.MILLIS).minusSeconds(3600);

    /**
     * Kabul kriteri: açılan, onaylanan, süresi dolan ve ödemesi reddedilip yeniden açılan rezervasyonlar. Son durumlar
     * olayların sonuncusu; huni her adımı bir kez tutar; rapor (yönetici, sağlayıcıyı seçerek) aynı satırları verir.
     */
    @Test
    void everyBookingEndsInItsLatestStatusAndEveryStepIsCountedOnce() throws Exception {
        UUID confirmed = booking();
        UUID expired = booking();
        UUID reopened = booking();
        publish(confirmed, BookingEventType.CREATED, 1, 0);
        publish(confirmed, BookingEventType.PAYMENT_REQUESTED, 2, 10);
        publish(confirmed, BookingEventType.CONFIRMED, 3, 20);
        publish(expired, BookingEventType.CREATED, 1, 1);
        publish(expired, BookingEventType.EXPIRED, 2, 600);
        publish(reopened, BookingEventType.CREATED, 1, 2);
        publish(reopened, BookingEventType.PAYMENT_REQUESTED, 2, 30);
        publish(reopened, BookingEventType.CREATED, 3, 31);
        publish(reopened, BookingEventType.PAYMENT_REQUESTED, 4, 40);
        publish(reopened, BookingEventType.CONFIRMED, 5, 41);

        waitFor(() -> count("SELECT count() FROM fact_booking_status_change FINAL" + mine()), n -> n == 10);
        waitFor(() -> count("SELECT count() FROM booking_current FINAL" + mine() + " AND version > 1"), n -> n == 3);

        assertThat(rows("SELECT toString(booking_id), status, version FROM booking_current FINAL" + mine()))
                .containsExactlyInAnyOrder(
                        confirmed + " CONFIRMED 3", expired + " EXPIRED 2", reopened + " CONFIRMED 5");
        assertThat(count("SELECT uniqExact(booking_id) FROM fact_booking_status_change FINAL" + mine()
                        + " AND version = 1"))
                .as("açılan rezervasyon: yeniden açılış ikinci kez sayılmaz")
                .isEqualTo(3);
        assertThat(count("SELECT count() FROM fact_booking_status_change FINAL" + mine() + " AND status = 'PAYING'"))
                .isEqualTo(3);
        assertThat(count("SELECT uniqExactMerge(bookings) FROM funnel_daily" + mine() + " AND status = 'PAYING'"))
                .as("huninin artımlı MV'si ingest kullanıcısının INSERT'inde de çalışır (DEFINER, ADR-0083)")
                .isEqualTo(2);

        Map<?, ?> page = report();
        assertThat((List<?>) page.get("items")).hasSize(3);
        assertThat(Instant.parse((String) Objects.requireNonNull(page.get("asOf"))))
                .isAfterOrEqualTo(start.plusSeconds(600));
    }

    /**
     * Tekrar gelen ve sıra dışı gelen olay: son durum en yüksek sürüm, her durum değişikliği tek satır. Aynı anahtar
     * aynı bölümde sırayla okunur: en son gönderilen (sürüm 1) yazıldıysa öncekiler de yazılmıştır. Ham satır sayısını
     * beklemek olmaz: ClickHouse'un arka plan birleştirmesi tekrarı her an silebilir.
     */
    @Test
    void duplicateAndOutOfOrderEventsLeaveOneRowPerChange() throws Exception {
        UUID booking = booking();
        publish(booking, BookingEventType.PAYMENT_REQUESTED, 2, 10);
        publish(booking, BookingEventType.PAYMENT_REQUESTED, 2, 10);
        publish(booking, BookingEventType.CREATED, 1, 0);

        waitFor(
                () -> count("SELECT count() FROM fact_booking_status_change FINAL" + mine() + " AND version = 1"),
                n -> n == 1);

        waitFor(
                () -> rows("SELECT status, version FROM booking_current FINAL" + mine()),
                r -> r.equals(List.of("PAYING 2")));
        assertThat(count("SELECT count() FROM fact_booking_status_change FINAL" + mine()))
                .isEqualTo(2);
    }

    /**
     * Ödeme: tekrar gelen istekte payment sonucu yeni bir olay kimliğiyle ama aynı sürüm ve anla yeniden yayınlar; aynı
     * tahsilat bir kez sayılır, iade eksi. Net gelir sıfır.
     */
    @Test
    void aRepublishedPaymentIsCountedOnceAndARefundIsNegative() throws Exception {
        UUID booking = booking();
        UUID payment = UUID.randomUUID();
        pay(booking, payment, PaymentEventType.CAPTURED, 2, 10);
        pay(booking, payment, PaymentEventType.CAPTURED, 2, 10);
        pay(booking, payment, PaymentEventType.REFUNDED, 3, 20);

        waitFor(() -> count("SELECT count() FROM fact_payment FINAL" + mine() + " AND version = 3"), n -> n == 1);

        assertThat(rows("SELECT outcome, toString(signed_amount) FROM fact_payment FINAL" + mine()
                        + " ORDER BY version"))
                .containsExactly("CAPTURED 480", "REFUNDED -480");
        assertThat(rows("SELECT toString(sum(signed_amount)) FROM fact_payment FINAL" + mine()))
                .containsExactly("0");
    }

    /**
     * Üyelik (ADR-0107): tekrar gelen ve geç gelen eski sürüm son durumu değiştirmez; ayrıldığı an kapandığı an. Yeniden
     * yayınlanan ücret bir kez sayılır, reddedilen hiç; rezervasyonun ödemelerine yazılmaz. Silme mesajı (ADR-0109) atlanır:
     * geçmiş rapor değişmez, DLT'ye kayıt düşmez.
     */
    @Test
    void membershipsEndInTheirLatestStateAndTheirFeesAreCountedOnce() throws Exception {
        UUID membership = booking();
        String key = membership.toString();
        join(key, membership, MembershipStatus.ACTIVE, 1, 0);
        join(key, membership, MembershipStatus.CANCELED, 3, 600);
        join(key, membership, MembershipStatus.ACTIVE, 2, 60);
        kafka.send(MEMBERSHIPS, key, null).get();
        join(key, booking(), MembershipStatus.ACTIVE, 99, 60);
        UUID payment = UUID.randomUUID();
        fee(membership, payment, MembershipPaymentEventType.CAPTURED);
        fee(membership, payment, MembershipPaymentEventType.CAPTURED);
        fee(membership, UUID.randomUUID(), MembershipPaymentEventType.DECLINED);
        fee(membership, UUID.randomUUID(), MembershipPaymentEventType.CAPTURED);

        waitFor(() -> count("SELECT count() FROM fact_membership_payment FINAL" + mine()), n -> n == 2);
        // Aynı anahtar sırayla okunur: en son gönderilen başka üyelik yazıldıysa öncekiler de yazılmıştır.
        waitFor(() -> count("SELECT count() FROM membership_current" + mine() + " AND version = 99"), n -> n == 1);

        assertThat(rows("SELECT status, toUnixTimestamp64Milli(started_at), toUnixTimestamp64Milli(ended_at) FROM"
                        + " membership_current FINAL" + mine() + " AND version < 99"))
                .containsExactly("CANCELED " + start.toEpochMilli() + " "
                        + start.plusSeconds(600).toEpochMilli());
        assertThat(rows("SELECT toString(sum(amount)) FROM fact_membership_payment FINAL" + mine()))
                .containsExactly("299.8");
        assertThat(count("SELECT count() FROM fact_payment" + mine())).isZero();
        assertThat(deadLetterKeys(MEMBERSHIPS + ".DLT", Set.of(key), Duration.ofSeconds(3)))
                .isEmpty();
    }

    /**
     * Katalog ve satış (ADR-0083): kaynağın bölümleri, etkinliğin son sürümü, satılanlar bölüm başına; aralık bölümsüz
     * tek satır. Satılamayan satış yazılmaz. İptal yeni sürümdür, durum son sürümden okunur.
     */
    @Test
    void theCatalogAndTheSalesReachTheirTables() throws Exception {
        UUID resource = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        UUID slots = UUID.randomUUID();
        UUID quantity = UUID.randomUUID();
        UUID rental = UUID.randomUUID();
        UUID rejected = UUID.randomUUID();
        catalog(
                resource.toString(),
                catalogEvent(CatalogEventType.RESOURCE_DEFINED, resource, 0)
                        .setResource(new ResourceDefinition(
                                "Ankara Arena",
                                List.of(new SectionCapacity("A", 3, true), new SectionCapacity("FLOOR", 500, false)),
                                null))
                        .build());
        catalog(
                event.toString(),
                entry(CatalogEventType.EVENT_PUBLISHED, resource, event, CatalogEntryStatus.PUBLISHED, 1, 1));
        sell(
                slots,
                sold(
                        slots,
                        new SlotsSold(event.toString(), List.of(new SectionUnits("A", 2), new SectionUnits("B", 1))),
                        10));
        sell(quantity, sold(quantity, new QuantitySold(event.toString(), "FLOOR", 4), 11));
        sell(rental, sold(rental, new RangeSold(resource.toString(), start, start.plusSeconds(7200)), 12));
        sell(
                rejected,
                saleEvent(rejected, SaleEventType.REJECTED, 13)
                        .setRejection("INV-BUS-0012")
                        .build());
        catalog(
                event.toString(),
                entry(CatalogEventType.EVENT_CANCELLED, resource, event, CatalogEntryStatus.CANCELLED, 2, 20));

        waitFor(
                () -> rows("SELECT status, version FROM dim_event FINAL" + mine()),
                r -> r.equals(List.of("CANCELLED 2")));
        // Aynı bölümde sıra korunur, bölümler arası korunmaz: her satışı ayrı bekle.
        waitFor(() -> count("SELECT count() FROM fact_sale FINAL" + mine()), n -> n == 4);

        assertThat(rows("SELECT section, toString(capacity), toString(numbered) FROM dim_resource_section FINAL"
                        + mine() + " ORDER BY section"))
                .containsExactly("A 3 true", "FLOOR 500 false");
        assertThat(rows("SELECT toString(booking_id), allocation, section, toString(units) FROM fact_sale FINAL"
                        + mine() + " ORDER BY allocation, section"))
                .containsExactlyInAnyOrder(
                        quantity + " QUANTITY FLOOR 4", rental + " RANGE  0", slots + " SLOT A 2", slots + " SLOT B 1");
        assertThat(rows("SELECT dateDiff('minute', range_start, range_end) FROM fact_sale FINAL" + mine()
                        + " AND allocation = 'RANGE'"))
                .containsExactly("120");
        waitFor(
                () -> count("SELECT toUnixTimestamp64Milli(max(occurred_at)) FROM ingest_watermark FINAL"
                        + " WHERE source = 'SALE'"),
                n -> n >= start.plusSeconds(12).toEpochMilli());
        waitFor(
                () -> count("SELECT toUnixTimestamp64Milli(max(occurred_at)) FROM ingest_watermark FINAL"
                        + " WHERE source = 'CATALOG'"),
                n -> n >= start.plusSeconds(20).toEpochMilli());
    }

    /** Geri alınan satış (ADR-0094): aynı anahtara birim 0 ve aralıksız satır; FINAL okumada satılan satır kalkar. */
    @Test
    void aReleasedSaleReplacesItsRowsWithZeroUnitsAndNoTimes() throws Exception {
        UUID event = UUID.randomUUID();
        UUID resource = UUID.randomUUID();
        UUID quantity = UUID.randomUUID();
        UUID rental = UUID.randomUUID();
        sell(quantity, sold(quantity, new QuantitySold(event.toString(), "FLOOR", 4), 11));
        sell(rental, sold(rental, new RangeSold(resource.toString(), start, start.plusSeconds(7200)), 12));
        waitFor(() -> count("SELECT count() FROM fact_sale FINAL" + mine()), n -> n == 2);

        sell(
                quantity,
                saleEvent(quantity, SaleEventType.RELEASED, 30)
                        .setProviderId(provider.toString())
                        .setSold(new QuantitySold(event.toString(), "FLOOR", 4))
                        .build());
        sell(
                rental,
                saleEvent(rental, SaleEventType.RELEASED, 31)
                        .setProviderId(provider.toString())
                        .setSold(new RangeSold(resource.toString(), start, start.plusSeconds(7200)))
                        .build());

        waitFor(
                () -> rows(
                        "SELECT toString(booking_id), toString(units), toString(range_start IS NULL) FROM fact_sale FINAL"
                                + mine() + " ORDER BY allocation"),
                r -> r.equals(List.of(quantity + " 0 1", rental + " 0 1")));
        assertThat(count("SELECT count() FROM fact_sale FINAL" + mine())).isEqualTo(2);
    }

    /** step-14.6'dan önceki satış sağlayıcısız: kapsamlanamaz, DLT'ye; arkasındaki satış yazılır. */
    @Test
    void aSaleWithoutAProviderGoesToTheDeadLetterTopic() throws Exception {
        UUID old = UUID.randomUUID();
        UUID next = UUID.randomUUID();
        sell(old, saleEvent(old, SaleEventType.SOLD, 1).build());
        sell(next, sold(next, new QuantitySold(UUID.randomUUID().toString(), "FLOOR", 1), 2));

        waitFor(() -> count("SELECT count() FROM fact_sale FINAL" + mine()), n -> n == 1);
        assertThat(deadLetterKeys(SALES + ".DLT", Set.of(old.toString()), Duration.ofSeconds(30)))
                .containsExactly(old.toString());
    }

    /**
     * Bozuk kayıt partiyi durdurmaz: okunamayan bayt ve sağlayıcısız ödeme (step-14.5'ten önceki şema) beklemeden DLT'ye,
     * arkasındaki olay yazılır.
     */
    @Test
    void aBadRecordGoesToTheDeadLetterTopicAndTheRestIsWritten() throws Exception {
        UUID booking = booking();
        UUID garbage = UUID.randomUUID();
        UUID withoutProvider = UUID.randomUUID();
        try (var raw = rawProducer()) {
            raw.send(new ProducerRecord<>(PAYMENTS, garbage.toString(), new byte[] {0, 1, 2, 3}))
                    .get();
        }
        PaymentEvent old = PaymentEvent.newBuilder(
                        paymentEvent(booking, withoutProvider, PaymentEventType.CAPTURED, 2, 5))
                .setProviderId(null)
                .build();
        kafka.send(PAYMENTS, booking.toString(), old).get();
        pay(booking, UUID.randomUUID(), PaymentEventType.CAPTURED, 2, 10);

        waitFor(() -> count("SELECT count() FROM fact_payment" + mine()), n -> n == 1);
        assertThat(deadLetterKeys(
                        PAYMENTS + ".DLT", Set.of(garbage.toString(), booking.toString()), Duration.ofSeconds(30)))
                .containsExactlyInAnyOrder(garbage.toString(), booking.toString());
    }

    /**
     * ClickHouse donukken (yanıt yok, bağlantı açık) olaylar kaybolmaz ve DLT'ye boşaltılmaz: her yazma 2 sn sonra
     * düşer (bağlantı almak da), parti bitmeyen üstel beklemeyle yeniden denenir, ClickHouse dönünce yazılır. 25 sn,
     * platformun dört denemesinden (deneme başına en çok yaklaşık 4 sn, aralarda 3,5 sn) uzun: onunla parti DLT'ye
     * giderdi.
     */
    @Test
    void whileClickHouseIsFrozenNothingIsLostOrDeadLettered() throws Exception {
        UUID booking = booking();
        ReservationClickHouse.pause();
        try {
            publish(booking, BookingEventType.CREATED, 1, 0);
            publish(booking, BookingEventType.EXPIRED, 2, 600);
            Thread.sleep(Duration.ofSeconds(25));
        } finally {
            ReservationClickHouse.unpause();
        }

        // Huni önce, son durum sonra yazılır: son durum geldiyse huni de gelmiştir.
        waitFor(() -> rows("SELECT status FROM booking_current FINAL" + mine()), r -> r.equals(List.of("EXPIRED")));
        assertThat(count("SELECT count() FROM fact_booking_status_change FINAL" + mine()))
                .isEqualTo(2);
        assertThat(deadLetterKeys(BOOKINGS + ".DLT", Set.of(booking.toString()), Duration.ofSeconds(5)))
                .isEmpty();
    }

    /**
     * Tüketici durdurulup yeniden başlatılınca kayıp yok: offset yalnızca yazılan partide ilerler. Durgunken birikenler
     * tablo başına birkaç toplu INSERT'le gelir, olay başına bir parça değil.
     */
    @Test
    void aStoppedConsumerCatchesUpWithoutLossInAFewInserts() throws Exception {
        List<UUID> bookings = new ArrayList<>();
        // Arka plan birleştirmesi parçaları saymadan önce birleştirebilir: test boyunca durur, parça = INSERT.
        admin("SYSTEM STOP MERGES fact_booking_status_change");
        try {
            listeners.stop();
            try {
                for (int i = 0; i < 60; i++) {
                    UUID booking = booking();
                    bookings.add(booking);
                    publish(booking, BookingEventType.CREATED, 1, i);
                }
            } finally {
                listeners.start();
            }

            waitFor(() -> count("SELECT count() FROM booking_current FINAL" + mine()), n -> n == bookings.size());
            assertThat(count("SELECT uniqExact(_part) FROM fact_booking_status_change" + mine()))
                    .as("partide tablo başına bir INSERT: en çok dinleyici thread'i kadar parça (3)")
                    .isLessThanOrEqualTo(3);
        } finally {
            admin("SYSTEM START MERGES fact_booking_status_change");
        }
    }

    /** Yönetici yetkisi isteyen komut (birleştirmeyi durdurmak); şemanın sahibinde yok. */
    private static void admin(String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(ReservationClickHouse.ADMIN);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private UUID booking() {
        // UUIDv7: açılış anı kimliğin ilk 48 bitinde (okuma modeli onu buradan okur).
        long millis = start.toEpochMilli();
        UUID random = UUID.randomUUID();
        long high = (millis << 16) | 0x7000L | (random.getMostSignificantBits() & 0x0FFFL);
        return new UUID(high, random.getLeastSignificantBits());
    }

    private void publish(UUID booking, BookingEventType type, long version, long secondsAfterStart) throws Exception {
        BookingEvent event = BookingEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(start.plusSeconds(secondsAfterStart))
                .setBookingId(booking.toString())
                .setCustomerId(UUID.randomUUID().toString())
                .setProviderId(provider.toString())
                .setAllocation(new QuantityAllocation(
                        UUID.randomUUID().toString(), "FLOOR", UUID.randomUUID().toString()))
                .setPrice(new Money(new BigDecimal("480.00"), "TRY"))
                .setExpiresAt(start.plusSeconds(600))
                .setRecipient(new Recipient())
                .setVersion(version)
                .build();
        kafka.send(BOOKINGS, booking.toString(), event).get();
    }

    private void pay(UUID booking, UUID payment, PaymentEventType type, long version, long secondsAfterStart)
            throws Exception {
        kafka.send(PAYMENTS, booking.toString(), paymentEvent(booking, payment, type, version, secondsAfterStart))
                .get();
    }

    private PaymentEvent paymentEvent(
            UUID booking, UUID payment, PaymentEventType type, long version, long secondsAfterStart) {
        return PaymentEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(start.plusSeconds(secondsAfterStart))
                .setBookingId(booking.toString())
                .setPaymentId(payment.toString())
                .setProviderId(provider.toString())
                .setAmount(new com.reservation.events.payment.Money(new BigDecimal("480.00"), "TRY"))
                .setVersion(version)
                .build();
    }

    private void join(String key, UUID membership, MembershipStatus status, long version, long secondsAfterStart)
            throws Exception {
        MembershipEvent event = MembershipEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setOccurredAt(start.plusSeconds(secondsAfterStart))
                .setMembershipId(membership.toString())
                .setVersion(version)
                .setStatus(status)
                .setCustomerId(UUID.randomUUID().toString())
                .setProviderId(provider.toString())
                .setPlanId(UUID.randomUUID().toString())
                .setPlanVersion(1)
                .setDiscountPercent(10)
                .setEarlyAccessHours(0)
                .setValidUntil(start.plusSeconds(600))
                .setCancelRequested(false)
                .setStartedAt(start)
                .build();
        kafka.send(MEMBERSHIPS, key, event).get();
    }

    private void fee(UUID membership, UUID payment, MembershipPaymentEventType type) throws Exception {
        MembershipPaymentEvent event = MembershipPaymentEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(start)
                .setMembershipId(membership.toString())
                .setPeriod(1)
                .setRequestKey("key")
                .setPaymentId(payment.toString())
                .setProviderId(provider.toString())
                .setAmount(new BigDecimal("149.90"))
                .setCurrency("TRY")
                .build();
        kafka.send(MEMBERSHIP_PAYMENTS, membership.toString(), event).get();
    }

    private void sell(UUID booking, SaleEvent event) throws Exception {
        kafka.send(SALES, booking.toString(), event).get();
    }

    private void catalog(String key, CatalogEvent event) throws Exception {
        kafka.send(CATALOG, key, event).get();
    }

    private SaleEvent sold(UUID booking, Object sold, long secondsAfterStart) {
        return saleEvent(booking, SaleEventType.SOLD, secondsAfterStart)
                .setProviderId(provider.toString())
                .setSold(sold)
                .build();
    }

    private SaleEvent.Builder saleEvent(UUID booking, SaleEventType type, long secondsAfterStart) {
        return SaleEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(start.plusSeconds(secondsAfterStart))
                .setBookingId(booking.toString())
                .setPaymentId(UUID.randomUUID().toString())
                .setHoldId(UUID.randomUUID().toString());
    }

    private CatalogEvent entry(
            CatalogEventType type,
            UUID resource,
            UUID event,
            CatalogEntryStatus status,
            long version,
            long secondsAfterStart) {
        return catalogEvent(type, resource, secondsAfterStart)
                .setEvent(new CatalogEntry(
                        event.toString(),
                        "Konser",
                        start.plusSeconds(86_400),
                        start.plusSeconds(86_400 + 10_800),
                        status,
                        version))
                .build();
    }

    private CatalogEvent.Builder catalogEvent(CatalogEventType type, UUID resource, long secondsAfterStart) {
        return CatalogEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(start.plusSeconds(secondsAfterStart))
                .setProviderId(provider.toString())
                .setResourceId(resource.toString());
    }

    private Map<?, ?> report() {
        String ada = ReservationKeycloak.accessToken("ada");
        return Objects.requireNonNull(client.get()
                .uri(uri -> uri.path("/api/v1/reports/bookings")
                        .queryParam("from", start.minusSeconds(1))
                        .queryParam("to", start.plusSeconds(3600))
                        .queryParam("providerId", provider)
                        .build())
                .headers(headers -> headers.setBearerAuth(ada))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Map.class)
                .returnResult()
                .getResponseBody());
    }

    private String mine() {
        return " WHERE provider_id = toUUID('" + provider + "')";
    }

    private static long count(String sql) throws SQLException {
        return Long.parseLong(rows(sql).getFirst());
    }

    /** Satırlar, sütunları boşlukla birleşik. */
    private static List<String> rows(String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(ReservationClickHouse.OWNER);
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(sql)) {
            int columns = result.getMetaData().getColumnCount();
            List<String> rows = new ArrayList<>();
            while (result.next()) {
                List<String> values = new ArrayList<>();
                for (int i = 1; i <= columns; i++) {
                    values.add(result.getString(i));
                }
                rows.add(String.join(" ", values));
            }
            return rows;
        }
    }

    private static <T> T waitFor(Callable<T> read, Predicate<T> done) throws Exception {
        Instant deadline = Instant.now().plus(PATIENCE);
        T value = read.call();
        while (!done.test(value)) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("beklenen duruma gelinmedi, son değer: " + value);
            }
            Thread.sleep(200);
            value = read.call();
        }
        return value;
    }

    private static KafkaProducer<String, byte[]> rawProducer() {
        return new KafkaProducer<>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, ReservationKafka.bootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class));
    }

    /** DLT'deki anahtarlardan aranan olanlar; hepsi gelene ya da {@code wait} geçene kadar okur. */
    private static Set<String> deadLetterKeys(String topic, Set<String> wanted, Duration wait) {
        Set<String> found = new HashSet<>();
        try (var consumer = new KafkaConsumer<String, byte[]>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                ReservationKafka.bootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "dlt-reader-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                ByteArrayDeserializer.class))) {
            consumer.subscribe(List.of(topic));
            Instant deadline = Instant.now().plus(wait);
            while (Instant.now().isBefore(deadline) && !found.containsAll(wanted)) {
                for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(500))) {
                    @Nullable String key = record.key();
                    if (key != null && wanted.contains(key)) {
                        found.add(key);
                    }
                }
            }
        }
        return found;
    }
}
