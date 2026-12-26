package com.reservation.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.inventory.QuantitySold;
import com.reservation.events.inventory.SaleEvent;
import com.reservation.events.inventory.SaleEventType;
import com.reservation.events.saga.InventoryCommand;
import com.reservation.events.saga.InventoryCommandType;
import com.reservation.events.saga.QuantityAllocation;
import com.reservation.platform.test.ReservationKeycloak;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Orkestrasyonda inventory (ADR-0076), uçtan uca: gerçek Kafka ve Apicurio Registry, PostgreSQL, Redis. Saga'nın satış
 * komutu ({@code inventory.commands}, CONFIRM_SALE) ayırmayı taşır; tutma müşteri adına satılır, sonuç
 * {@code inventory.events}'e yayınlanır. İptalde (RELEASE_SALE, ADR-0094) satış geri alınır.
 *
 * <p>Topic'ler uygulamanın bağlamı boyunca paylaşılır: her test yalnızca kendi rezervasyonunun anahtarına bakar.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(BookingSaleIT.Topics.class)
class BookingSaleIT {

    private static final Duration WAIT = Duration.ofSeconds(30);

    record Hold(String id) {}

    /** Topic'i üreticisi (saga) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {

        @Bean
        NewTopic inventoryCommandsForTest() {
            return TopicBuilder.name("inventory.commands").partitions(3).build();
        }
    }

    @DynamicPropertySource
    static void keycloak(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcTemplate database;

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @Autowired
    ConsumerFactory<?, ?> consumers;

    final String orhan = ReservationKeycloak.accessToken("orhan");
    final String ayse = ReservationKeycloak.accessToken("ayse");
    final UUID ayseId = ReservationKeycloak.subject(ayse);
    final String booking = UUID.randomUUID().toString();
    final String payment = UUID.randomUUID().toString();

    String event;

    @BeforeEach
    void publishedEvent() {
        event = TestEvents.publishedWithStanding(client, orhan);
    }

    @Test
    void aPaidBookingIsSold() throws Exception {
        String hold = held(2);

        confirmSale(hold);

        SaleEvent sold = salesOf(1).getFirst();
        assertThat(sold.getType()).isEqualTo(SaleEventType.SOLD);
        assertThat(sold.getPaymentId()).isEqualTo(payment);
        assertThat(sold.getHoldId()).isEqualTo(hold);
        assertThat(sold.getRejection()).isNull();
        assertThat(soldInPool()).isEqualTo(2);
    }

    /** Para alındı ama tutma yok (düştü ya da hiç olmadı): REJECTED, nedeniyle; saga iade ettirir. */
    @Test
    void aLostHoldIsRejected() throws Exception {
        confirmSale(UUID.randomUUID().toString());

        SaleEvent rejected = salesOf(1).getFirst();
        assertThat(rejected.getType()).isEqualTo(SaleEventType.REJECTED);
        assertThat(rejected.getRejection()).isEqualTo("INV-BUS-0012");
        assertThat(soldInPool()).isZero();
    }

    /**
     * Komut en az bir kez gelir, saga süresi geçeni yeniden gönderir: iki kez gelen satış tutmayı bir kez satar; ikinci
     * satış aynı satışı döner, yeniden yayınlanır. inventory rezervasyonun ayırmasını artık saklamaz.
     */
    @Test
    void repeatedCommandsSellOnce() throws Exception {
        String hold = held(3);

        confirmSale(hold);
        salesOf(1);
        confirmSale(hold);

        assertThat(salesOf(2)).extracting(SaleEvent::getType).containsOnly(SaleEventType.SOLD);
        assertThat(soldInPool()).isEqualTo(3);
        assertThat(allocations()).isZero();
    }

    /**
     * İptal (ADR-0094): satış geri alınır, havuzun satılanı düşer, RELEASED geri alınanı ve sağlayıcıyı taşır. Tekrar gelen
     * komut satışı yeniden geri almaz, RELEASED birimsiz yeniden yayınlanır ({@code sale.released_at}).
     */
    @Test
    void aCancelledSaleIsReleasedOnceAndRepublished() throws Exception {
        String hold = held(2);
        confirmSale(hold);
        salesOf(1);

        releaseSale(hold, "CUSTOMER");
        SaleEvent released = salesOf(2).getLast();
        releaseSale(hold, "CUSTOMER");
        SaleEvent again = salesOf(3).getLast();

        assertThat(released.getType()).isEqualTo(SaleEventType.RELEASED);
        assertThat(released.getPaymentId()).isEqualTo(payment);
        assertThat(released.getProviderId()).isNotNull();
        assertThat(released.getSold()).isInstanceOfSatisfying(QuantitySold.class, sold -> {
            assertThat(sold.getSection()).isEqualTo("SAHA");
            assertThat(sold.getQuantity()).isEqualTo(2);
        });
        assertThat(soldInPool()).isZero();
        assertThat(again.getType()).isEqualTo(SaleEventType.RELEASED);
        assertThat(again.getSold()).isNull();
        assertThat(database.queryForObject(
                        "select released_at is not null from sale where hold_id = ?",
                        Boolean.class,
                        UUID.fromString(hold)))
                .isTrue();
    }

    /** Satışı olmayan tutmanın geri alınması: RELEASE_REJECTED, {@code INV-BUS-0022}; rezervasyon onaylı kalır. */
    @Test
    void aReleaseWithoutASaleIsRejected() throws Exception {
        releaseSale(UUID.randomUUID().toString(), "EVENT_CANCELLED");

        SaleEvent rejected = salesOf(1).getFirst();
        assertThat(rejected.getType()).isEqualTo(SaleEventType.RELEASE_REJECTED);
        assertThat(rejected.getRejection()).isEqualTo("INV-BUS-0022");
    }

    private String held(int quantity) {
        Hold hold = client.post()
                .uri("/api/v1/events/{id}/sections/SAHA/holds", event)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("quantity", quantity))
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isCreated()
                .returnResult(Hold.class)
                .getResponseBody();
        return Objects.requireNonNull(hold).id();
    }

    private int allocations() {
        Integer count = database.queryForObject(
                "select count(*) from booking_allocation where booking_id = ?",
                Integer.class,
                UUID.fromString(booking));
        return count == null ? 0 : count;
    }

    private void confirmSale(String hold) throws Exception {
        InventoryCommand command = InventoryCommand.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(InventoryCommandType.CONFIRM_SALE)
                .setIssuedAt(Instant.now())
                .setSagaId(UUID.randomUUID().toString())
                .setBookingId(booking)
                .setCustomerId(ayseId.toString())
                .setPaymentId(payment)
                .setAllocation(new QuantityAllocation(event, "SAHA", hold))
                .build();
        kafka.send("inventory.commands", booking, command).get(10, TimeUnit.SECONDS);
    }

    private void releaseSale(String hold, String reason) throws Exception {
        InventoryCommand command = InventoryCommand.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(InventoryCommandType.RELEASE_SALE)
                .setIssuedAt(Instant.now())
                .setSagaId(UUID.randomUUID().toString())
                .setBookingId(booking)
                .setCustomerId(ayseId.toString())
                .setPaymentId(payment)
                .setAllocation(new QuantityAllocation(event, "SAHA", hold))
                .setReason(reason)
                .build();
        kafka.send("inventory.commands", booking, command).get(10, TimeUnit.SECONDS);
    }

    private int soldInPool() {
        Integer sold = database.queryForObject(
                "select sold from event_pool where event_id = ? and section = 'SAHA'",
                Integer.class,
                UUID.fromString(event));
        return sold == null ? 0 : sold;
    }

    /** Rezervasyonun satış olayları, yayın sırasıyla; yeni bir tüketici grubuyla topic'in başından. */
    private List<SaleEvent> salesOf(int expected) {
        List<SaleEvent> found = new ArrayList<>();
        Instant deadline = Instant.now().plus(WAIT);
        try (Consumer<?, ?> consumer =
                consumers.createConsumer("booking-sale-it-" + UUID.randomUUID(), "booking-sale-it", null)) {
            consumer.subscribe(List.of("inventory.events"));
            while (found.size() < expected && Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                    if (booking.equals(record.key())) {
                        found.add((SaleEvent) Objects.requireNonNull(record.value()));
                    }
                }
            }
        }
        assertThat(found).as("inventory.events, anahtar %s", booking).hasSize(expected);
        return found;
    }
}
