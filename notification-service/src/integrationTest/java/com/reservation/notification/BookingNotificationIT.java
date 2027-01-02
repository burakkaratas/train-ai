package com.reservation.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.Recipient;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.events.membership.MembershipNoticeEvent;
import com.reservation.events.membership.MembershipNoticeType;
import com.reservation.platform.test.ReservationKafka;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Olaydan e-postaya (ADR-0072): gerçek Kafka, Apicurio Registry ve Mailpit. booking'in yayınladığı olayı burada test
 * yayınlar (aynı şema, aynı serializer); notification okur, alıcıyı gerçek Keycloak'tan bulur (ADR-0108) ve e-postayı Mailpit'e yollar. Tekrar gelen olay ikinci
 * e-postayı göndermez, okunamayan mesaj beklemeden DLT'ye düşer. Gönderilemeyen bildirim: {@code UnsentNotificationIT}.
 */
@SpringBootTest(
        properties = {
            // Yeniden deneme kısa: test DLT'yi saniyeler içinde görsün.
            "reservation.kafka.retry.attempts=2",
            "reservation.kafka.retry.initial-interval=100ms",
            "reservation.kafka.retry.max-interval=200ms"
        })
class BookingNotificationIT {

    static final String TOPIC = "booking.events";
    static final String DEAD_LETTER = "booking.events.DLT";

    /** Olayın taşıdığı adres artık okunmaz (ADR-0108): hiçbir testte bu adrese e-posta gitmemeli. */
    static final String ADDRESS_IN_THE_EVENT = "olaydaki@reservation.test";

    /** infra/compose.yaml'daki imajla aynı. */
    static final GenericContainer<?> MAILPIT = new GenericContainer<>("axllent/mailpit:v1.35.1")
            .withExposedPorts(1025, 8025)
            .waitingFor(Wait.forHttp("/readyz").forPort(8025));

    static {
        MAILPIT.start();
    }

    @DynamicPropertySource
    static void mail(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerAdminApi(registry);
        registry.add("spring.mail.host", MAILPIT::getHost);
        registry.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
    }

    /** Topic'i üreticisi (booking) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {
        @Bean
        NewTopic bookingEventsForTest() {
            return TopicBuilder.name(TOPIC).partitions(3).build();
        }

        @Bean
        NewTopic membershipNoticesForTest() {
            return TopicBuilder.name("membership-notice.events").partitions(3).build();
        }
    }

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @BeforeEach
    void emptyMailbox() throws Exception {
        HTTP.send(
                HttpRequest.newBuilder(mailpit("/api/v1/messages")).DELETE().build(),
                HttpResponse.BodyHandlers.discarding());
    }

    @Test
    void aCreatedBookingSendsAMailInTheUsersLanguage() throws Exception {
        BookingEvent event = event(BookingEventType.CREATED, customer("john"));

        kafka.send(TOPIC, event.getBookingId(), event).get();

        JsonNode mail = waitFor(() -> messagesTo("john@reservation.test"), list -> list.size() == 1)
                .getFirst();
        assertThat(mail.path("Subject").asString()).isEqualTo("Your booking is received");
        String text = text(mail.path("ID").asString());
        assertThat(text)
                .contains(event.getBookingId())
                .contains("Event and section:")
                .contains("SAHA");
    }

    @Test
    void theSameEventTwiceSendsOneMail() throws Exception {
        BookingEvent event = event(BookingEventType.CONFIRMED, customer("ayse"));

        kafka.send(TOPIC, event.getBookingId(), event).get();
        kafka.send(TOPIC, event.getBookingId(), event).get();
        // Sonraki olay aynı bölümde (aynı anahtar): o işlendiğinde öncekiler de işlenmiştir.
        BookingEvent marker = event(BookingEventType.EXPIRED, customer("ayse"), event.getBookingId());
        kafka.send(TOPIC, marker.getBookingId(), marker).get();

        List<JsonNode> mails = waitFor(() -> messagesTo("ayse@reservation.test"), list -> list.size() >= 2);
        assertThat(mails)
                .extracting(mail -> mail.path("Subject").asString())
                .containsExactlyInAnyOrder("Rezervasyonunuz onaylandı", "Rezervasyonunuzun süresi doldu");
    }

    /** Üyelik bildirimi (ADR-0106) kendi topic'inden, aynı yoldan; tekrarı ikinci e-postayı göndermez. */
    @Test
    void aMembershipNoticeSendsOneMail() throws Exception {
        String id = UUID.randomUUID().toString();
        MembershipNoticeEvent welcome = membershipNotice(id, MembershipNoticeType.WELCOME);
        MembershipNoticeEvent marker = membershipNotice(id, MembershipNoticeType.EXPIRED);
        for (MembershipNoticeEvent event : List.of(welcome, welcome, marker)) {
            kafka.send("membership-notice.events", id, event).get();
        }

        List<JsonNode> mails = waitFor(() -> messagesTo("orhan@reservation.test"), list -> list.size() >= 2);
        assertThat(mails)
                .extracting(mail -> mail.path("Subject").asString())
                .containsExactlyInAnyOrder("Üyeliğiniz başladı", "Üyeliğiniz sona erdi");
    }

    private static MembershipNoticeEvent membershipNotice(String id, MembershipNoticeType type) {
        return MembershipNoticeEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(Instant.now())
                .setMembershipId(id)
                .setPlanName("Altın")
                .setAmount(new BigDecimal("149.90"))
                .setCurrency("TRY")
                .setValidUntil(Instant.now())
                .setPayBy(Instant.now())
                .setCustomerId(customer("orhan").toString())
                .build();
    }

    /** Avro olmayan baytlar: deserializer okuyamaz, yeniden denenmeden DLT'ye. Dinleyici durmaz, sonraki olay işlenir. */
    @Test
    void anUnreadableMessageGoesToTheDeadLetterTopicAndTheListenerGoesOn() throws Exception {
        String key = UUID.randomUUID().toString();
        try (var producer = new KafkaProducer<String, byte[]>(Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, ReservationKafka.bootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class))) {
            producer.send(new ProducerRecord<>(TOPIC, key, "not avro".getBytes(StandardCharsets.UTF_8)))
                    .get();
        }
        BookingEvent next = event(BookingEventType.CREATED, customer("zeynep"));
        kafka.send(TOPIC, next.getBookingId(), next).get();

        ConsumerRecord<String, byte[]> dead = deadLetter(key);
        assertThat(new String(dead.value(), StandardCharsets.UTF_8)).isEqualTo("not avro");
        assertThat(header(dead, "kafka_dlt-exception-fqcn"))
                .isEqualTo("org.springframework.kafka.support.serializer.DeserializationException");
        assertThat(header(dead, "kafka_dlt-original-topic")).isEqualTo(TOPIC);
        assertThat(waitFor(() -> messagesTo("zeynep@reservation.test"), list -> list.size() == 1))
                .hasSize(1);
    }

    /** Hesabı silinmiş müşteri (ADR-0108): olaydaki eski adrese de e-posta gitmez, olay DLT'ye düşmez; sıradaki işlenir. */
    @Test
    void aDeletedAccountGetsNoMailAndTheListenerGoesOn() throws Exception {
        BookingEvent deleted = event(BookingEventType.CREATED, UUID.randomUUID());
        kafka.send(TOPIC, deleted.getBookingId(), deleted).get();
        BookingEvent marker = event(BookingEventType.CONFIRMED, customer("ada"), deleted.getBookingId());
        kafka.send(TOPIC, marker.getBookingId(), marker).get();

        assertThat(waitFor(() -> messagesTo("ada@reservation.test"), list -> !list.isEmpty()))
                .hasSize(1);
        assertThat(messagesTo(ADDRESS_IN_THE_EVENT)).isEmpty();
    }

    /** Realm'deki kullanıcının kimliği: alıcıyı notification bununla gerçek Keycloak'tan okur. */
    static UUID customer(String username) {
        return ReservationKeycloak.subject(ReservationKeycloak.accessToken(username));
    }

    static BookingEvent event(BookingEventType type, UUID customerId) {
        return event(type, customerId, UUID.randomUUID().toString());
    }

    static BookingEvent event(BookingEventType type, UUID customerId, String bookingId) {
        String eventId = UUID.randomUUID().toString();
        return BookingEvent.newBuilder()
                .setEventId(eventId)
                .setType(type)
                .setOccurredAt(Instant.now())
                .setBookingId(bookingId)
                .setCustomerId(customerId.toString())
                .setProviderId(UUID.randomUUID().toString())
                .setAllocation(
                        type == BookingEventType.CREATED
                                ? new QuantityAllocation(UUID.randomUUID().toString(), "SAHA", eventId)
                                : new SlotAllocation(UUID.randomUUID().toString(), eventId))
                .setPrice(new Money(new BigDecimal("250.00"), "TRY"))
                .setExpiresAt(Instant.now().plusSeconds(600))
                .setRecipient(new Recipient(ADDRESS_IN_THE_EVENT, "tr"))
                .build();
    }

    static ConsumerRecord<String, byte[]> deadLetter(String key) throws InterruptedException {
        try (var consumer = new KafkaConsumer<String, byte[]>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                ReservationKafka.bootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                ByteArrayDeserializer.class))) {
            consumer.subscribe(List.of(DEAD_LETTER));
            Instant deadline = Instant.now().plusSeconds(30);
            while (Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(500))) {
                    if (key.equals(record.key())) {
                        return record;
                    }
                }
            }
        }
        throw new AssertionError("DLT'de " + key + " anahtarlı kayıt yok");
    }

    static String header(ConsumerRecord<?, ?> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? "" : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static List<JsonNode> messagesTo(String address) throws Exception {
        JsonNode body = JSON.readTree(get("/api/v1/messages"));
        List<JsonNode> found = new ArrayList<>();
        for (JsonNode message : body.path("messages")) {
            for (JsonNode to : message.path("To")) {
                if (address.equals(to.path("Address").asString())) {
                    found.add(message);
                }
            }
        }
        return found;
    }

    private static String text(String id) throws Exception {
        return JSON.readTree(get("/api/v1/message/" + id)).path("Text").asString();
    }

    private static String get(String path) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(mailpit(path)).build(), HttpResponse.BodyHandlers.ofString())
                .body();
    }

    private static URI mailpit(String path) {
        return URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path);
    }

    /** Koşul sağlanana kadar (en çok 30 s) yeniden okur. */
    private static <T> T waitFor(ThrowingSupplier<T> read, Predicate<T> done) throws Exception {
        Instant deadline = Instant.now().plusSeconds(30);
        T value = read.get();
        while (!done.test(value) && Instant.now().isBefore(deadline)) {
            Thread.sleep(200);
            value = read.get();
        }
        assertThat(done.test(value)).as("30 s içinde: %s", value).isTrue();
        return value;
    }

    @FunctionalInterface
    interface ThrowingSupplier<T> {
        T get() throws Exception;
    }
}
