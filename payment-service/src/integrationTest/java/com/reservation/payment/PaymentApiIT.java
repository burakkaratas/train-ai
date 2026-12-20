package com.reservation.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationKeycloak;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/** Ödeme, uçtan uca (ADR-0047): gerçek sunucu, Keycloak, PostgreSQL; sağlayıcı sahte (süreç içinde). */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class PaymentApiIT {

    record Amount(double amount, String currency) {}

    record Payment(
            String id,
            String bookingId,
            String customerId,
            @Nullable String providerId,
            Amount amount,
            String method,
            String status,
            @Nullable String declineReason) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    @Autowired
    JdbcClient jdbc;

    final String booking = ReservationKeycloak.serviceToken("booking-service");
    final String ayse = ReservationKeycloak.accessToken("ayse");
    final UUID bookingId = UUID.randomUUID();
    final UUID customerId = UUID.randomUUID();

    private String body(String method) {
        return body(bookingId, method, "750.00", "TRY");
    }

    private String body(UUID booking, String method, String amount, String currency) {
        return """
                {"bookingId": "%s", "customerId": "%s", "amount": {"amount": %s, "currency": "%s"}, "method": "%s"}""".formatted(booking, customerId, amount, currency, method);
    }

    private RestTestClient.ResponseSpec pay(@Nullable String key, String body) {
        return pay(booking, key, body);
    }

    private RestTestClient.ResponseSpec pay(String token, @Nullable String key, String body) {
        return client.post()
                .uri("/api/v1/payments")
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    if (key != null) {
                        headers.set("Idempotency-Key", key);
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange();
    }

    private Payment paid(String key, String body) {
        Payment payment = pay(key, body)
                .expectStatus()
                .isCreated()
                .expectBody(Payment.class)
                .returnResult()
                .getResponseBody();
        assertThat(payment).isNotNull();
        return payment;
    }

    private List<String> statuses() {
        return jdbc.sql("select status from payment where booking_id = :booking order by id")
                .param("booking", bookingId)
                .query((rs, row) -> String.valueOf(rs.getString("status")))
                .list();
    }

    @Test
    void theMoneyIsCaptured() {
        String key = UUID.randomUUID().toString();

        Payment payment = pay(key, body("card"))
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueMatches("Location", ".*/api/v1/payments/[0-9a-f-]{36}$")
                .expectHeader()
                .doesNotExist("Idempotent-Replayed")
                .expectBody(Payment.class)
                .returnResult()
                .getResponseBody();

        assertThat(payment).isNotNull();
        assertThat(payment.status()).isEqualTo("CAPTURED");
        assertThat(payment.bookingId()).isEqualTo(bookingId.toString());
        assertThat(payment.customerId()).isEqualTo(customerId.toString());
        assertThat(payment.amount()).isEqualTo(new Amount(750.00, "TRY"));
        assertThat(jdbc.sql("select provider_reference from payment where id = cast(:id as uuid)")
                        .param("id", payment.id())
                        .query(String.class)
                        .single())
                .isEqualTo("sim_" + payment.id());
    }

    /** Aynı anahtar ve aynı gövde: para ikinci kez alınmaz, aynı ödeme döner. */
    @Test
    void aRepeatedRequestReplaysThePayment() {
        String key = UUID.randomUUID().toString();
        Payment first = paid(key, body("card"));

        Payment again = pay(key, body("card"))
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("Idempotent-Replayed", "true")
                .expectBody(Payment.class)
                .returnResult()
                .getResponseBody();

        assertThat(again).isEqualTo(first);
        assertThat(statuses()).containsExactly("CAPTURED");
    }

    /** Tekrar ödemeyi güncel durumuyla okur: arada iade edildiyse REFUNDED. */
    @Test
    void aReplayShowsTheCurrentState() {
        String key = UUID.randomUUID().toString();
        Payment first = paid(key, body("card"));
        refund(first.id()).expectStatus().isOk();

        pay(key, body("card"))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("REFUNDED");
    }

    @Test
    void theSameKeyWithAnotherBodyIsRejected() {
        String key = UUID.randomUUID().toString();
        paid(key, body("card"));

        pay(key, body(bookingId, "card", "751.00", "TRY"))
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-BUS-0004");
        assertThat(statuses()).containsExactly("CAPTURED");
    }

    @Test
    void theKeyIsRequired() {
        pay(null, body("card"))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-VAL-0011");
        assertThat(statuses()).isEmpty();
    }

    /** Anahtar çağıran servisle saklanır: iki servisin aynı anahtarı ayrı isteklerdir. */
    @Test
    void keysAreScopedToTheCallingService() {
        String key = UUID.randomUUID().toString();
        paid(key, body("card-declined"));

        pay(ReservationKeycloak.serviceToken("notification-service"), key, body("card-declined"))
                .expectStatus()
                .isCreated();
        assertThat(statuses()).containsExactly("DECLINED", "DECLINED");
    }

    @Test
    void aDeclineIsAPaymentToo() {
        Payment declined = paid(UUID.randomUUID().toString(), body("card-insufficient"));

        assertThat(declined.status()).isEqualTo("DECLINED");
        assertThat(declined.declineReason()).isEqualTo("INSUFFICIENT_FUNDS");

        // Reddedilen ödeme etkin değil: yeni anahtarla yeni ödeme açılır.
        assertThat(paid(UUID.randomUUID().toString(), body("card")).status()).isEqualTo("CAPTURED");
        assertThat(statuses()).containsExactly("DECLINED", "CAPTURED");
    }

    @Test
    void aBookingIsNotChargedTwice() {
        paid(UUID.randomUUID().toString(), body("card"));

        pay(UUID.randomUUID().toString(), body("card"))
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PAY-BUS-0001");
        assertThat(statuses()).containsExactly("CAPTURED");
    }

    /** Hata saklanmaz: aynı anahtarla yeniden denemek işi yeniden yapar. */
    @Test
    void anUnreachableProviderIsABadGatewayAndCanBeRetried() {
        String key = UUID.randomUUID().toString();

        pay(key, body("card-unavailable"))
                .expectStatus()
                .isEqualTo(502)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PAY-API-0001");
        pay(key, body("card-unavailable")).expectStatus().isEqualTo(502);

        assertThat(statuses()).containsExactly("FAILED", "FAILED");
        assertThat(paid(UUID.randomUUID().toString(), body("card")).status()).isEqualTo("CAPTURED");
    }

    /** Aynı anahtarla aynı anda gelen istekler: para bir kez alınır; öbürleri ya tekrar (200) ya sürüyor (409). */
    @Test
    void concurrentRequestsWithTheSameKeyChargeOnce() throws Exception {
        String key = UUID.randomUUID().toString();
        List<Integer> codes = concurrently(10, i -> pay(key, body("card")));

        assertThat(codes).containsOnlyOnce(201).allMatch(code -> code == 201 || code == 200 || code == 409);
        assertThat(statuses()).containsExactly("CAPTURED");
    }

    /** Ayrı anahtarlarla aynı rezervasyon: tablodaki kısmi tekil indeks birini yazar, öbürleri 409. */
    @Test
    void concurrentPaymentsForOneBookingChargeOnce() throws Exception {
        List<Integer> codes = concurrently(10, i -> pay(UUID.randomUUID().toString(), body("card")));

        assertThat(codes).containsOnlyOnce(201).allMatch(code -> code == 201 || code == 409);
        assertThat(statuses()).containsExactly("CAPTURED");
    }

    @Test
    void aCapturedPaymentIsRefundedOnce() {
        Payment payment = paid(UUID.randomUUID().toString(), body("card"));

        refund(payment.id())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("REFUNDED");
        refund(payment.id())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("REFUNDED");
        assertThat(statuses()).containsExactly("REFUNDED");

        // İade edilen ödeme etkin değil: rezervasyon yeniden ödenebilir.
        assertThat(paid(UUID.randomUUID().toString(), body("card")).status()).isEqualTo("CAPTURED");
    }

    @Test
    void onlyACapturedPaymentIsRefunded() {
        Payment declined = paid(UUID.randomUUID().toString(), body("card-declined"));

        refund(declined.id())
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PAY-BUS-0003")
                .jsonPath("$.detail")
                .isEqualTo(
                        "Ödeme iade edilemez; yalnızca alınmış ödeme iade edilir (durumu DECLINED): " + declined.id());
        refund(UUID.randomUUID().toString())
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PAY-BUS-0002");
    }

    @Test
    void aPaymentIsRead() {
        Payment payment = paid(UUID.randomUUID().toString(), body("card"));

        client.get()
                .uri("/api/v1/payments/{id}", payment.id())
                .headers(headers -> headers.setBearerAuth(booking))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Payment.class)
                .isEqualTo(payment);
    }

    record Payments(List<Payment> items) {}

    /** Rezervasyonun ödemeleri (ADR-0044): reddedilen de listelenir, açılış sırasıyla; başkasınınki görünmez. */
    @Test
    void theBookingsPaymentsAreListed() {
        Payment declined = paid(UUID.randomUUID().toString(), body("card-declined"));
        Payment captured = paid(UUID.randomUUID().toString(), body("card"));
        paid(UUID.randomUUID().toString(), body(UUID.randomUUID(), "card", "750.00", "TRY"));

        client.get()
                .uri("/api/v1/payments?bookingId={id}", bookingId)
                .headers(headers -> headers.setBearerAuth(booking))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Payments.class)
                .isEqualTo(new Payments(List.of(declined, captured)));
        client.get()
                .uri("/api/v1/payments?bookingId={id}", UUID.randomUUID())
                .headers(headers -> headers.setBearerAuth(booking))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Payments.class)
                .isEqualTo(new Payments(List.of()));
    }

    @Test
    void listingNeedsABookingAndAService() {
        client.get()
                .uri("/api/v1/payments")
                .headers(headers -> headers.setBearerAuth(booking))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PLT-VAL-0002");
        client.get()
                .uri("/api/v1/payments?bookingId={id}", bookingId)
                .headers(headers -> headers.setBearerAuth(ayse))
                .exchange()
                .expectStatus()
                .isForbidden();
    }

    @Test
    void anUnknownCurrencyIsInvalid() {
        pay(UUID.randomUUID().toString(), body(bookingId, "card", "750.00", "ZZZ"))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo("PAY-VAL-0001");
    }

    @Test
    void customersCannotPayDirectly() {
        pay(ayse, UUID.randomUUID().toString(), body("card")).expectStatus().isForbidden();
        assertThat(statuses()).isEmpty();
    }

    /** Ödemenin sağlayıcısı (ADR-0057): booking tekliften gelen sağlayıcıyı isteğe koyar, ödeme onu saklar. */
    @Test
    void theProviderIsKeptWithThePayment() {
        UUID provider = UUID.randomUUID();
        String body = """
                {"bookingId": "%s", "customerId": "%s", "providerId": "%s",
                 "amount": {"amount": 750.00, "currency": "TRY"}, "method": "card"}""".formatted(bookingId, customerId, provider);

        assertThat(paid(UUID.randomUUID().toString(), body).providerId()).isEqualTo(provider.toString());
        assertThat(providers()).containsExactly(provider);
    }

    /**
     * Eski ödemelerin sağlayıcısı (ADR-0057, geçiş uç noktası): rezervasyonun sağlayıcısız bütün ödemelerine yazılır,
     * yazılmış olan değişmez, başka rezervasyonun ödemesine dokunulmaz.
     */
    @Test
    void oldPaymentsGetTheProviderOfTheirBooking() {
        UUID provider = UUID.randomUUID();
        paid(UUID.randomUUID().toString(), body("card-declined"));
        paid(UUID.randomUUID().toString(), body("card"));
        UUID other = UUID.randomUUID();
        paid(UUID.randomUUID().toString(), body(other, "card", "750.00", "TRY"));

        assignProvider(booking, bookingId, provider).expectStatus().isNoContent();
        assignProvider(booking, bookingId, UUID.randomUUID()).expectStatus().isNoContent();

        assertThat(providers()).containsExactly(provider, provider);
        assertThat(jdbc.sql("select provider_id from payment where booking_id = :booking")
                        .param("booking", other)
                        .query(UUID.class)
                        .list())
                .containsOnlyNulls();
    }

    @Test
    void onlyAServiceAssignsAProviderAndBothIdsAreRequired() {
        assignProvider(ayse, bookingId, UUID.randomUUID()).expectStatus().isForbidden();
        client.post()
                .uri("/api/v1/payments/provider-assignments")
                .headers(headers -> headers.setBearerAuth(booking))
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"bookingId": "%s"}""".formatted(bookingId))
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    private RestTestClient.ResponseSpec assignProvider(String token, UUID booking, UUID provider) {
        return client.post()
                .uri("/api/v1/payments/provider-assignments")
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"bookingId": "%s", "providerId": "%s"}""".formatted(booking, provider))
                .exchange();
    }

    private List<@Nullable UUID> providers() {
        return jdbc.sql("select provider_id from payment where booking_id = :booking order by id")
                .param("booking", bookingId)
                .query(UUID.class)
                .list();
    }

    private RestTestClient.ResponseSpec refund(String id) {
        return client.post()
                .uri("/api/v1/payments/{id}/refund", id)
                .headers(headers -> headers.setBearerAuth(booking))
                .exchange();
    }

    interface Call {
        RestTestClient.ResponseSpec call(int index);
    }

    private static List<Integer> concurrently(int count, Call call) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < count; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    start.await();
                    return call.call(index)
                            .returnResult(String.class)
                            .getStatus()
                            .value();
                }));
            }
            start.countDown();
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> future : futures) {
                codes.add(future.get());
            }
            return codes;
        }
    }
}
