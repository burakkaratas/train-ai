package com.reservation.membership;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.events.membership.MembershipEvent;
import com.reservation.events.membership.MembershipNoticeEvent;
import com.reservation.events.membership.MembershipNoticeType;
import com.reservation.events.membership.MembershipPaymentCommand;
import com.reservation.events.membership.MembershipStatus;
import com.reservation.events.payment.MembershipPaymentEvent;
import com.reservation.events.payment.MembershipPaymentEventType;
import com.reservation.membership.application.port.in.MembershipProgress;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Üye olma ve ücret (ADR-0104), uçtan uca: gerçek sunucu, Keycloak, PostgreSQL, Kafka. payment'ın yerine test: komutu okur,
 * sonucu yayınlar. Zamanlanmış iş 200 ms'de bir çalışır; süreler veritabanında geriye alınarak denenir.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "membership.deadlines.interval=200ms")
@AutoConfigureRestTestClient
@Import(MembershipApiIT.Topics.class)
class MembershipApiIT {

    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final String API = "/api/v1/memberships";

    /** Topic'i üreticisi (payment) açar; burada test açar. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {

        @Bean
        NewTopic membershipPaymentEventsForTest() {
            return TopicBuilder.name("membership-payment.events").partitions(3).build();
        }
    }

    record Terms(int number, BigDecimal amount) {}

    record Membership(
            UUID id,
            UUID planId,
            Terms plan,
            String status,
            boolean paymentInProgress,
            @Nullable String paymentFailure,
            @Nullable Instant validUntil,
            @Nullable Terms renewal,
            @Nullable Instant cancelRequestedAt) {}

    record Page(List<Membership> items, @Nullable UUID next) {}

    record Plan(UUID id, UUID providerId) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MembershipProgress progress;

    @Autowired
    KafkaTemplate<String, Object> kafka;

    @Autowired
    ConsumerFactory<?, ?> consumers;

    /** Müşterinin sağlayıcı başına bir açık üyeliği olur: önceki testinki kapatılır. */
    @BeforeEach
    void noOpenMembership() {
        jdbc.sql("update membership set status = 'CANCELED', due_at = null").update();
    }

    @Test
    void aCapturedFeeStartsTheMembershipAndPublishesItsWholeState() {
        Plan plan = plan(149);

        Membership pending = subscribed(plan);
        assertThat(pending.status()).isEqualTo("PENDING_PAYMENT");
        assertThat(pending.paymentInProgress()).isTrue();
        MembershipPaymentCommand command = commands(pending.id(), 1).getFirst();
        assertThat(command.getAmount().getAmount()).isEqualByComparingTo("149");
        assertThat(command.getProviderId()).isEqualTo(plan.providerId().toString());

        paid(command, MembershipPaymentEventType.CAPTURED);

        Membership active = await(pending.id(), "ACTIVE");
        assertThat(active.paymentInProgress()).isFalse();
        MembershipEvent event = events(pending.id(), 1).getFirst();
        assertThat(event.getStatus()).isEqualTo(MembershipStatus.ACTIVE);
        assertThat(event.getProviderId()).isEqualTo(plan.providerId().toString());
        assertThat(event.getDiscountPercent()).isEqualTo(10);
        assertThat(event.getValidUntil().toEpochMilli())
                .isEqualTo(Objects.requireNonNull(active.validUntil()).toEpochMilli());
    }

    /** Kabul ölçütü: aynı anahtar aynı üyeliği döner; aynı anda gelen farklı anahtarlardan biri açar. Tek ücret istenir. */
    @Test
    void repeatedAndConcurrentRequestsAskForOneFee() throws Exception {
        Plan plan = plan(100);
        List<Callable<Integer>> requests = new ArrayList<>();
        CyclicBarrier together = new CyclicBarrier(6);
        for (int i = 0; i < 6; i++) {
            requests.add(() -> {
                together.await(20, TimeUnit.SECONDS);
                return subscribe("ayse", plan, 1, "card", UUID.randomUUID().toString())
                        .returnResult()
                        .getStatus()
                        .value();
            });
        }
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> response : executor.invokeAll(requests)) {
                statuses.add(response.get());
            }
            assertThat(statuses).containsExactlyInAnyOrder(202, 409, 409, 409, 409, 409);
        }
        problem(subscribe("ayse", plan, 1, "card", UUID.randomUUID().toString()), 409, "MBR-BUS-0006");

        String key = UUID.randomUUID().toString();
        Membership first = body(subscribe("john", plan, 1, "card", key));
        var repeated = subscribe("john", plan, 1, "card", key);
        repeated.expectHeader().valueEquals("Idempotent-Replayed", "true");
        assertThat(body(repeated).id()).isEqualTo(first.id());
        assertThat(requestedFees(plan)).isEqualTo(2);
    }

    /** Kabul ölçütü: reddedilen ödeme üyeliği açmaz, olay yayınlamaz; başka yöntemle yeniden denenir. */
    @Test
    void aDeclinedFeeDoesNotStartTheMembershipUntilARetrySucceeds() {
        Membership pending = subscribed(plan(100));
        MembershipPaymentCommand first = commands(pending.id(), 1).getFirst();

        paid(first, MembershipPaymentEventType.DECLINED);
        Membership declined = awaitFailure(pending.id());
        assertThat(declined.status()).isEqualTo("PENDING_PAYMENT");
        assertThat(declined.paymentFailure()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(published(pending.id())).isZero();

        retry(pending.id(), "ayse").expectStatus().isAccepted();
        problem(retry(pending.id(), "ayse"), 409, "MBR-BUS-0008");
        problem(send(HttpMethod.POST, API + "/" + pending.id() + "/cancel", "ayse", null, null), 409, "MBR-BUS-0009");
        MembershipPaymentCommand second = commands(pending.id(), 2).getLast();
        assertThat(second.getRequestKey()).isNotEqualTo(first.getRequestKey());
        assertThat(second.getMethod()).isEqualTo("card-2");
        // İlk denemenin tekrar gelen reddi ikinciyi bitirmez: bitirseydi neden ilkininki olurdu, ikincininki atlanırdı.
        paid(first, MembershipPaymentEventType.DECLINED);
        paid(second, MembershipPaymentEventType.FAILED);
        assertThat(awaitFailure(pending.id()).paymentFailure()).isEqualTo("provider-unreachable");

        retry(pending.id(), "ayse").expectStatus().isAccepted();
        paid(commands(pending.id(), 3).getLast(), MembershipPaymentEventType.CAPTURED);

        assertThat(await(pending.id(), "ACTIVE").paymentFailure()).isNull();
    }

    @Test
    void onlyTheSeenVersionOfAnOpenPlanIsJoined() {
        Plan plan = plan(100);
        String path = "/api/v1/plans/" + plan.id();
        send(HttpMethod.POST, path + "/versions", "orhan", null, terms(200))
                .expectStatus()
                .isOk();

        problem(subscribe("ayse", plan, 1, "card", UUID.randomUUID().toString()), 409, "MBR-BUS-0005");
        send(HttpMethod.POST, path + "/close", "orhan", null, null)
                .expectStatus()
                .isOk();
        problem(subscribe("ayse", plan, 2, "card", UUID.randomUUID().toString()), 409, "MBR-BUS-0004");
        problem(subscribe("ayse", new Plan(UUID.randomUUID(), plan.providerId()), 1, "card", "k"), 404, "MBR-BUS-0001");
        problem(subscribe("ayse", plan, 0, "card", "k"), 400, "PLT-VAL-0001");
        assertThat(requestedFees(plan)).isZero();
    }

    @Test
    void someoneElsesMembershipIsNotFound() {
        Membership membership = subscribed(plan(100));
        String path = API + "/" + membership.id();

        problem(send(HttpMethod.GET, path, "john", null, null), 404, "MBR-BUS-0007");
        problem(send(HttpMethod.POST, path + "/cancel", "john", null, null), 404, "MBR-BUS-0007");
        problem(retry(membership.id(), "john"), 404, "MBR-BUS-0007");
        assertThat(list("john", "?limit=100").items())
                .extracting(Membership::id)
                .doesNotContain(membership.id());
        assertThat(list("ayse", "?limit=1").items()).extracting(Membership::id).containsExactly(membership.id());
    }

    /**
     * Kabul ölçütü (step-15.7): sağlayıcı yalnızca kendi planının üyelerini görür. Üyenin kim olduğu yanıtta yok; ücreti
     * alınmamış üyelik listede yok.
     */
    @Test
    void aProviderSeesOnlyTheMembersOfItsOwnPlans() {
        Membership active = active();
        String path = "/api/v1/plans/" + active.planId() + "/members";
        subscribe("john", planOf(active), 1, "card", UUID.randomUUID().toString())
                .expectStatus()
                .isAccepted();

        for (String username : List.of("orhan", "ada")) {
            String body = Objects.requireNonNull(send(HttpMethod.GET, path, username, null, null)
                    .expectStatus()
                    .isOk()
                    .expectBody(String.class)
                    .returnResult()
                    .getResponseBody());
            assertThat(body)
                    .contains("\"id\":\"" + active.id() + "\"", "\"status\":\"ACTIVE\"", "\"cancelRequested\":false")
                    .containsOnlyOnce("\"planVersion\"")
                    .doesNotContain(ReservationKeycloak.subject(ReservationKeycloak.accessToken("ayse"))
                            .toString())
                    .doesNotContain("@");
        }
        problem(send(HttpMethod.GET, path, "zeynep", null, null), 404, "MBR-BUS-0001");
        problem(send(HttpMethod.GET, path, "ayse", null, null), 403, "PLT-SEC-0002");
        problem(send(HttpMethod.GET, path + "?limit=101", "orhan", null, null), 400, "PLT-VAL-0001");
    }

    /** İptal dönem sonunda: üyelik o ana kadar ACTIVE, sonra CANCELED; ikisi de yayınlanır. */
    @Test
    void aCanceledMembershipEndsWithItsPeriod() {
        Membership active = active();

        Membership canceling = canceled(active.id());
        assertThat(canceling.status()).isEqualTo("ACTIVE");
        assertThat(canceling.cancelRequestedAt()).isNotNull();
        assertThat(canceled(active.id())).as("tekrarı").isEqualTo(canceling);
        problem(subscribe("ayse", planOf(active), 1, "card", UUID.randomUUID().toString()), 409, "MBR-BUS-0006");

        past(active.id(), "valid_until");
        await(active.id(), "CANCELED");
        assertThat(events(active.id(), 3))
                .extracting(MembershipEvent::getStatus)
                .containsExactly(MembershipStatus.ACTIVE, MembershipStatus.ACTIVE, MembershipStatus.CANCELED);
        assertThat(events(active.id(), 3))
                .extracting(MembershipEvent::getVersion)
                .isSorted();
        subscribed(planOf(active));
    }

    /** Saat: sonucu gelmeyen komut aynı anahtarla yeniden gider; ödenmeyen düşer; dönemi biten yenilenir. */
    @Test
    void theClockResendsExpiresAndEndsPeriods() {
        Membership waiting = subscribed(plan(100));
        past(waiting.id(), "payment_resend_at");
        List<MembershipPaymentCommand> commands = commands(waiting.id(), 2);
        assertThat(commands)
                .extracting(MembershipPaymentCommand::getRequestKey)
                .containsOnly(commands.getFirst().getRequestKey());

        paid(commands.getFirst(), MembershipPaymentEventType.FAILED);
        assertThat(awaitFailure(waiting.id()).paymentFailure()).isEqualTo("provider-unreachable");
        past(waiting.id(), "pay_by");
        await(waiting.id(), "EXPIRED");
        assertThat(published(waiting.id())).isZero();

        Membership ended = active();
        past(ended.id(), "valid_until");
        assertThat(await(ended.id(), "PAST_DUE").paymentInProgress()).isTrue();
    }

    /**
     * Kabul ölçütü (step-15.6): hatırlatılan sürümün ücreti alınamaz, üyelik PAST_DUE; kendiliğinden yeniden denenir; müşteri
     * başka yöntemle öder, yeni dönem başlar.
     */
    @Test
    void aFailedRenewalIsPastDueRetriedAndPaidByTheCustomer() {
        Membership active = active();
        newVersion(active.planId(), 200);
        past(active.id(), "remind_at");
        assertThat(awaitUntil(active.id(), read -> read.renewal() != null).renewal())
                .isEqualTo(new Terms(2, new BigDecimal("200.00")));
        newVersion(active.planId(), 300);

        past(active.id(), "valid_until");
        MembershipPaymentCommand renewal = commands(active.id(), 2).getLast();
        assertThat(renewal.getAmount().getAmount()).as("hatırlatılan sürüm").isEqualByComparingTo("200");
        assertThat(renewal.getPeriod()).isEqualTo(2);
        paid(renewal, MembershipPaymentEventType.DECLINED);
        awaitUntil(active.id(), read -> read.paymentFailure() != null);

        past(active.id(), "payment_retry_at");
        MembershipPaymentCommand retry = commands(active.id(), 3).getLast();
        assertThat(retry.getRequestKey()).endsWith(":2:2");
        paid(retry, MembershipPaymentEventType.DECLINED);
        awaitUntil(active.id(), read -> read.paymentFailure() != null);
        retry(active.id(), "ayse").expectStatus().isAccepted();
        paid(commands(active.id(), 4).getLast(), MembershipPaymentEventType.CAPTURED);

        Membership renewed = await(active.id(), "ACTIVE");
        assertThat(renewed.plan().number()).isEqualTo(2);
        assertThat(renewed.validUntil()).isAfter(Instant.now().plus(Duration.ofDays(27)));
        assertThat(notices(active.id(), 3))
                .extracting(MembershipNoticeEvent::getType)
                .containsExactly(
                        MembershipNoticeType.WELCOME,
                        MembershipNoticeType.RENEWAL_REMINDER,
                        MembershipNoticeType.PAYMENT_FAILED);
        assertThat(notices(active.id(), 3))
                .allSatisfy(notice -> assertThat(notice.toString())
                        .as("ADR-0108: bildirim adres taşımaz")
                        .doesNotContain("@"));
        assertThat(jdbc.sql("select m::text from membership m where id = :id")
                        .param("id", active.id())
                        .query(String.class)
                        .single())
                .doesNotContain("@");
        assertThat(notices(active.id(), 3))
                .extracting(MembershipNoticeEvent::getCustomerId)
                .containsOnly(ReservationKeycloak.subject(ReservationKeycloak.accessToken("ayse"))
                        .toString());
    }

    /** Kabul ölçütü (step-15.6): süresinde alınamayan yenileme üyeliği bitirir; müşteri yeniden üye olabilir. */
    @Test
    void anUnpaidRenewalExpires() {
        Membership active = active();
        past(active.id(), "valid_until");
        paid(commands(active.id(), 2).getLast(), MembershipPaymentEventType.FAILED);
        awaitUntil(active.id(), read -> read.paymentFailure() != null);

        past(active.id(), "pay_by");

        await(active.id(), "EXPIRED");
        assertThat(notices(active.id(), 3).getLast().getType()).isEqualTo(MembershipNoticeType.EXPIRED);
        problem(retry(active.id(), "ayse"), 409, "MBR-BUS-0008");
        subscribed(planOf(active));
    }

    /** Kabul ölçütü (step-15.6): işi aynı anda koşan kopyalar dönemin ücretini bir kez ister. */
    @Test
    void copiesProcessingAtTheSameTimeAskForOneRenewalFee() throws Exception {
        Membership active = active();
        CyclicBarrier together = new CyclicBarrier(4);
        List<Callable<Integer>> copies = Collections.nCopies(4, () -> {
            together.await(20, TimeUnit.SECONDS);
            return progress.processDue();
        });
        past(active.id(), "valid_until");
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<Integer> copy : executor.invokeAll(copies)) {
                copy.get();
            }
        }

        assertThat(await(active.id(), "PAST_DUE").paymentInProgress()).isTrue();
        assertThat(jdbc.sql("select period from membership where id = :id")
                        .param("id", active.id())
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql("""
                                select count(*) from outbox_event
                                 where topic = 'membership-payment.commands' and message_key = :key""")
                        .param("key", active.id().toString())
                        .query(Integer.class)
                        .single())
                .as("ilk ücret ve bir yenileme")
                .isEqualTo(2);
    }

    private void newVersion(UUID plan, int amount) {
        send(HttpMethod.POST, "/api/v1/plans/" + plan + "/versions", "orhan", null, terms(amount))
                .expectStatus()
                .isOk();
    }

    private List<MembershipNoticeEvent> notices(UUID id, int expected) {
        return messages("membership-notice.events", id, MembershipNoticeEvent.class, expected);
    }

    private Membership active() {
        Membership pending = subscribed(plan(100));
        paid(commands(pending.id(), 1).getFirst(), MembershipPaymentEventType.CAPTURED);
        return await(pending.id(), "ACTIVE");
    }

    /** Bekleyen anı ve işin bakacağı anı geçmişe alır. Sütun testin kendi sabiti. */
    private void past(UUID id, String column) {
        // Dönemin sonu geldiyse hatırlatması, son ödeme anı geldiyse yeniden denemesi de geçmiştir.
        String passed = switch (column) {
            case "valid_until" -> ", remind_at = null";
            case "pay_by" -> ", payment_retry_at = null";
            default -> "";
        };
        jdbc.sql("update membership set " + column + " = :at, due_at = :at" + passed + " where id = :id")
                .param("at", OffsetDateTime.now(ZoneOffset.UTC).minusSeconds(1))
                .param("id", id)
                .update();
    }

    private Plan plan(int amount) {
        return Objects.requireNonNull(send(
                        HttpMethod.POST,
                        "/api/v1/plans",
                        "orhan",
                        null,
                        "{\"name\": \"Altın\", \"terms\": " + terms(amount) + "}")
                .expectStatus()
                .isCreated()
                .expectBody(Plan.class)
                .returnResult()
                .getResponseBody());
    }

    private static Plan planOf(Membership membership) {
        return new Plan(membership.planId(), membership.planId());
    }

    private static String terms(int amount) {
        return "{\"amount\": " + amount + ", \"currency\": \"TRY\", \"periodMonths\": 1, \"discountPercent\": 10}";
    }

    private Membership subscribed(Plan plan) {
        return body(subscribe("ayse", plan, 1, "card", UUID.randomUUID().toString()));
    }

    private RestTestClient.ResponseSpec subscribe(String username, Plan plan, int version, String method, String key) {
        return send(
                HttpMethod.POST,
                API,
                username,
                key,
                "{\"planId\": \"" + plan.id() + "\", \"planVersion\": " + version + ", \"paymentMethod\": \"" + method
                        + "\"}");
    }

    private RestTestClient.ResponseSpec retry(UUID id, String username) {
        return send(
                HttpMethod.POST,
                API + "/" + id + "/payment",
                username,
                UUID.randomUUID().toString(),
                "{\"paymentMethod\": \"card-2\"}");
    }

    private Membership canceled(UUID id) {
        return Objects.requireNonNull(send(HttpMethod.POST, API + "/" + id + "/cancel", "ayse", null, null)
                .expectStatus()
                .isOk()
                .expectBody(Membership.class)
                .returnResult()
                .getResponseBody());
    }

    /** 202 ve üyeliğin adresi. */
    private static Membership body(RestTestClient.ResponseSpec response) {
        var result = response.expectStatus()
                .isAccepted()
                .expectBody(Membership.class)
                .returnResult();
        Membership membership = Objects.requireNonNull(result.getResponseBody());
        assertThat(Objects.requireNonNull(result.getResponseHeaders().getLocation())
                        .getPath())
                .isEqualTo(API + "/" + membership.id());
        return membership;
    }

    private Page list(String username, String query) {
        return Objects.requireNonNull(send(HttpMethod.GET, API + query, username, null, null)
                .expectStatus()
                .isOk()
                .expectBody(Page.class)
                .returnResult()
                .getResponseBody());
    }

    private Membership read(UUID id) {
        return Objects.requireNonNull(send(HttpMethod.GET, API + "/" + id, "ayse", null, null)
                .expectStatus()
                .isOk()
                .expectBody(Membership.class)
                .returnResult()
                .getResponseBody());
    }

    private Membership await(UUID id, String status) {
        return await(id, status, false);
    }

    private Membership awaitFailure(UUID id) {
        return await(id, "PENDING_PAYMENT", true);
    }

    private Membership await(UUID id, String status, boolean failed) {
        return awaitUntil(id, read -> read.status().equals(status) && (!failed || read.paymentFailure() != null));
    }

    private Membership awaitUntil(UUID id, Predicate<Membership> reached) {
        Instant deadline = Instant.now().plus(WAIT);
        Membership membership = read(id);
        while (Instant.now().isBefore(deadline) && !reached.test(membership)) {
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
            membership = read(id);
        }
        assertThat(membership).matches(reached);
        return membership;
    }

    /** payment'ın yerine: komutun sonucu, komutun anahtarıyla. */
    private void paid(MembershipPaymentCommand command, MembershipPaymentEventType type) {
        var event = MembershipPaymentEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(Instant.now())
                .setMembershipId(command.getMembershipId())
                .setPeriod(command.getPeriod())
                .setRequestKey(command.getRequestKey())
                .setPaymentId(UUID.randomUUID().toString())
                .setDeclineReason(type == MembershipPaymentEventType.DECLINED ? "INSUFFICIENT_FUNDS" : null)
                .build();
        kafka.send("membership-payment.events", command.getMembershipId(), event)
                .join();
    }

    private List<MembershipPaymentCommand> commands(UUID id, int expected) {
        return messages("membership-payment.commands", id, MembershipPaymentCommand.class, expected);
    }

    private List<MembershipEvent> events(UUID id, int expected) {
        return messages("membership.events", id, MembershipEvent.class, expected);
    }

    /** Topic'te üyeliğin mesajları, yayın sırasıyla; yeni bir tüketici grubuyla başından. */
    private <T> List<T> messages(String topic, UUID id, Class<T> type, int expected) {
        List<T> found = new ArrayList<>();
        Instant deadline = Instant.now().plus(WAIT);
        try (Consumer<?, ?> consumer = consumers.createConsumer("it-" + UUID.randomUUID(), "it", null)) {
            consumer.subscribe(List.of(topic));
            while (found.size() < expected && Instant.now().isBefore(deadline)) {
                for (ConsumerRecord<?, ?> record : consumer.poll(Duration.ofMillis(500))) {
                    if (id.toString().equals(record.key())) {
                        found.add(type.cast(Objects.requireNonNull(record.value())));
                    }
                }
            }
        }
        assertThat(found).as("%s, anahtar %s", topic, id).hasSize(expected);
        return found;
    }

    /** Outbox'a yazılmış olaylar: yayını beklemeden, "yayınlanmadı" kesin görülür. */
    private int published(UUID id) {
        return jdbc.sql("select count(*) from outbox_event where topic = 'membership.events' and message_key = :key")
                .param("key", id.toString())
                .query(Integer.class)
                .single();
    }

    private int requestedFees(Plan plan) {
        return jdbc.sql("""
                        select count(*) from outbox_event o join membership m on m.id::text = o.message_key
                         where o.topic = 'membership-payment.commands' and m.plan_id = :plan""").param("plan", plan.id()).query(Integer.class).single();
    }

    private RestTestClient.ResponseSpec send(
            HttpMethod method, String uri, String username, @Nullable String key, @Nullable String body) {
        var request = client.method(method).uri(uri).headers(headers -> {
            headers.setBearerAuth(ReservationKeycloak.accessToken(username));
            if (key != null) {
                headers.set("Idempotency-Key", key);
            }
        });
        return body == null
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON).body(body).exchange();
    }

    private static void problem(RestTestClient.ResponseSpec response, int status, String code) {
        response.expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }
}
