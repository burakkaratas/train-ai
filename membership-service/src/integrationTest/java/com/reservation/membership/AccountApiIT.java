package com.reservation.membership;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.NewTopic;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.web.client.RestClient;

/**
 * Hesap silme ve kişisel veri (ADR-0108), uçtan uca: gerçek Keycloak ve PostgreSQL. Silinecek kullanıcıyı test açar;
 * realm'in kullanıcılarını başka testler kullanıyor.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"membership.account-deletion.interval=200ms", "membership.account-deletion.retry-after=200ms"})
@AutoConfigureRestTestClient
@Import(AccountApiIT.Topics.class)
class AccountApiIT {

    private static final String API = "/api/v1/account";
    private static final String PASSWORD = "uzun-bir-sifre-1";
    private static final Duration WAIT = Duration.ofSeconds(30);

    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {

        @Bean
        NewTopic membershipPaymentEventsForAccountTest() {
            return TopicBuilder.name("membership-payment.events").partitions(3).build();
        }
    }

    record Account(
            @Nullable String email,
            @Nullable String firstName,
            @Nullable String lastName,
            @Nullable String locale,
            @Nullable Instant registeredAt,
            @Nullable Instant termsAcceptedAt) {}

    record Created(UUID id) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerAdminApi(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    @Test
    void theUserReadsOnlyItsOwnData() {
        String email = newUser();

        var response = send(HttpMethod.GET, API, token(email), null);
        response.expectHeader().valueEquals("Cache-Control", "no-store");
        Account account = Objects.requireNonNull(response.expectStatus()
                .isOk()
                .expectBody(Account.class)
                .returnResult()
                .getResponseBody());

        assertThat(account.email()).isEqualTo(email);
        assertThat(account.firstName()).isEqualTo("Silinecek");
        assertThat(account.lastName()).isEqualTo("Kişi");
        assertThat(account.locale()).isEqualTo("en");
        assertThat(account.registeredAt())
                .isBetween(Instant.now().minusSeconds(300), Instant.now().plusSeconds(60));
        assertThat(account.termsAcceptedAt())
                .as("kabulü yalnızca kayıt formu yazar")
                .isNull();
    }

    /**
     * Kabul ölçütü (#95): açık üyelik biter, kullanıcı Keycloak'tan silinir, e-posta hiçbir tabloda kalmaz. Ücretinin sonucu
     * beklenen üyelik varken silinmez.
     */
    @Test
    void theAccountIsDeletedOnceItsPaymentIsSettled() {
        String email = newUser();
        String token = token(email);
        UUID customer = ReservationKeycloak.subject(token);
        UUID plan = plan();
        UUID membership = Objects.requireNonNull(subscribe(token, plan)
                        .expectStatus()
                        .isAccepted()
                        .expectBody(Created.class)
                        .returnResult()
                        .getResponseBody())
                .id();

        send(HttpMethod.DELETE, API, token, null).expectStatus().isAccepted();
        send(HttpMethod.DELETE, API, token, null).expectStatus().isAccepted();
        await(() ->
                jdbc.sql("""
                                select next_attempt_at > requested_at from account_deletion where customer_id = :customer""").param("customer", customer).query(Boolean.class).single());
        assertThat(userStatus(customer).value()).as("ücretin sonucu bekleniyor").isEqualTo(200);
        problem(subscribe(token, plan()), 409, "MBR-BUS-0011");

        // payment'ın sonucu: para alındı, dönem sürüyor.
        jdbc.sql("""
                        update membership set status = 'ACTIVE', payment_resend_at = null, started_at = now(),
                               valid_until = now() + interval '20 days', due_at = now() + interval '20 days'
                         where id = :id""").param("id", membership).update();

        await(() -> userStatus(customer).value() == 404);
        await(() -> jdbc.sql("select completed_at is not null from account_deletion where customer_id = :customer")
                .param("customer", customer)
                .query(Boolean.class)
                .single());
        assertThat(jdbc.sql("select status || ' ' || (valid_until <= now()) from membership where id = :id")
                        .param("id", membership)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED true");
        assertThat(tablesContaining(email)).isEmpty();
        problem(send(HttpMethod.GET, API, token, null), 404, "MBR-BUS-0012");
        send(HttpMethod.DELETE, API, token, null).expectStatus().isAccepted();
    }

    @Test
    void aProviderAndAnAdministratorCannotDeleteTheirAccount() {
        for (String username : List.of("orhan", "ada")) {
            problem(send(HttpMethod.DELETE, API, ReservationKeycloak.accessToken(username), null), 409, "MBR-BUS-0010");
        }
        assertThat(jdbc.sql("select count(*) from account_deletion where customer_id = :orhan")
                        .param("orhan", ReservationKeycloak.subject(ReservationKeycloak.accessToken("orhan")))
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    /** Servisin şemasındaki her tablonun her satırı metne çevrilip aranır; yeni tablo eklenince kendiliğinden kapsanır. */
    private List<String> tablesContaining(String email) {
        List<String> tables = jdbc.sql("""
                        select quote_ident(table_name) from information_schema.tables
                         where table_schema = current_schema() and table_type = 'BASE TABLE'""")
                .query((rs, _) -> Objects.requireNonNull(rs.getString(1)))
                .list();
        assertThat(tables).contains("membership", "outbox_event", "account_deletion");
        return tables.stream()
                .filter(table -> jdbc.sql("select exists (select 1 from " + table
                                + " t where strpos(t::text, :email) > 0 or strpos(t::text, :hex) > 0)")
                        .param("email", email)
                        // bytea metne onaltılık çevrilir: outbox'ın Avro gövdesi.
                        .param("hex", hex(email))
                        .query(Boolean.class)
                        .single())
                .toList();
    }

    private static String hex(String text) {
        return HexFormat.of().formatHex(text.getBytes(StandardCharsets.UTF_8));
    }

    private UUID plan() {
        return Objects.requireNonNull(send(
                                HttpMethod.POST,
                                "/api/v1/plans",
                                ReservationKeycloak.accessToken("orhan"),
                                "{\"name\": \"Altın\", \"terms\": {\"amount\": 100, \"currency\": \"TRY\","
                                        + " \"periodMonths\": 1, \"discountPercent\": 10}}")
                        .expectStatus()
                        .isCreated()
                        .expectBody(Created.class)
                        .returnResult()
                        .getResponseBody())
                .id();
    }

    private RestTestClient.ResponseSpec subscribe(String token, UUID plan) {
        return send(
                HttpMethod.POST,
                "/api/v1/memberships",
                token,
                "{\"planId\": \"" + plan + "\", \"planVersion\": 1, \"paymentMethod\": \"card\"}");
    }

    private RestTestClient.ResponseSpec send(HttpMethod method, String path, String token, @Nullable String body) {
        var request = client.method(method)
                .uri(path)
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", UUID.randomUUID().toString());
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

    private static void await(BooleanSupplier condition) {
        Instant deadline = Instant.now().plus(WAIT);
        while (!condition.getAsBoolean()) {
            assertThat(Instant.now()).as("beklenen durum gelmedi").isBefore(deadline);
            LockSupport.parkNanos(Duration.ofMillis(100).toNanos());
        }
    }

    private static String token(String email) {
        return ReservationKeycloak.accessToken(email, PASSWORD);
    }

    private static RestClient admin() {
        return RestClient.builder()
                .baseUrl(ReservationKeycloak.issuerUri().replace("/realms/", "/admin/realms/") + "/users")
                .defaultHeader("Authorization", "Bearer " + ReservationKeycloak.masterAdminToken())
                .defaultStatusHandler(HttpStatusCode::isError, (_, _) -> {})
                .build();
    }

    private static HttpStatusCode userStatus(UUID id) {
        return admin().get().uri("/{id}", id).retrieve().toBodilessEntity().getStatusCode();
    }

    /** Kendi kaydolan müşteri gibi: kullanıcı adı e-posta. */
    private static String newUser() {
        String email = "silinecek-" + UUID.randomUUID() + "@example.test";
        var created = admin().post()
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "username",
                        email,
                        "email",
                        email,
                        "emailVerified",
                        true,
                        "enabled",
                        true,
                        "firstName",
                        "Silinecek",
                        "lastName",
                        "Kişi",
                        "attributes",
                        Map.of("locale", List.of("en")),
                        "credentials",
                        List.of(Map.of("type", "password", "value", PASSWORD, "temporary", false))))
                .retrieve()
                .toEntity(String.class);
        assertThat(created.getStatusCode().value()).as(created.getBody()).isEqualTo(201);
        return email;
    }
}
