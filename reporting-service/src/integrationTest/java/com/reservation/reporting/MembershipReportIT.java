package com.reservation.reporting;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.platform.test.ReservationClickHouse;
import com.reservation.platform.test.ReservationKeycloak;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Üyelik raporları, uçtan uca (ADR-0107): gerçek sunucu, Keycloak, ClickHouse. Satırları test şemanın sahibiyle yazar;
 * dinleyiciler kapalı (besleme {@code ReadModelIngestIT}'te), önbellek kapalı.
 */
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"spring.kafka.listener.auto-startup=false", "reporting.cache.ttl=1ms"})
@AutoConfigureRestTestClient
class MembershipReportIT {

    static final LocalDate FROM = LocalDate.parse("2026-12-01");
    static final LocalDate TO = LocalDate.parse("2027-01-01");
    static final Instant BEFORE = Instant.parse("2026-11-10T12:00:00Z");
    static final Instant DURING = Instant.parse("2026-12-10T12:00:00Z");
    static final Instant LATER = Instant.parse("2026-12-20T12:00:00Z");
    static final Instant AFTER = Instant.parse("2027-01-05T12:00:00Z");

    record Members(
            long current,
            long pastDue,
            long leaving,
            long atStart,
            long joined,
            long left,
            @Nullable Double churn) {}

    record PlanMembers(UUID planId, Members members) {}

    record Report(
            Members total,
            List<PlanMembers> plans,
            @Nullable Instant asOf) {}

    record Day(LocalDate day, String currency, double amount, long payments) {}

    record Revenue(List<Day> days, @Nullable Instant asOf) {}

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    RestTestClient client;

    final UUID provider = UUID.randomUUID();
    final UUID gold = UUID.randomUUID();
    final UUID silver = UUID.randomUUID();

    /**
     * Dönemin başında altında dört üye: biri dönemde, biri dönemden sonra ayrılır, birinin ücreti gecikti, biri iptal
     * istedi. Dönemde katılıp dönemde ayrılan "ayrılan"da var, oranda yok: 1/4, 2/4 değil.
     */
    @Test
    void membersAreCountedPerPlanAndTheChurnIsOfTheMembersAtTheStart() throws SQLException {
        membership(provider, gold, "CANCELED", BEFORE, DURING, true);
        membership(provider, gold, "EXPIRED", BEFORE, AFTER, false);
        membership(provider, gold, "PAST_DUE", BEFORE, null, false);
        membership(provider, gold, "ACTIVE", BEFORE, null, true);
        membership(provider, gold, "CANCELED", DURING, LATER, true);
        membership(provider, gold, "ACTIVE", DURING, null, false);
        membership(provider, gold, "ACTIVE", AFTER, null, false);
        membership(provider, silver, "ACTIVE", DURING, null, false);
        watermark("MEMBERSHIP", AFTER);

        Report report = report("ada", "memberships", provider, Report.class);

        assertThat(report.plans())
                .containsExactly(
                        new PlanMembers(gold, new Members(4, 1, 1, 4, 2, 2, 0.25)),
                        new PlanMembers(silver, new Members(1, 0, 0, 0, 1, 0, null)));
        assertThat(report.total()).isEqualTo(new Members(5, 1, 1, 4, 3, 2, 0.25));
        assertThat(report.asOf()).isAfterOrEqualTo(AFTER);
    }

    /** Aynı ücret iki kez yazıldı: bir kez sayılır. Para birimleri toplanmaz; aralığın dışı yok. */
    @Test
    void thePlanRevenueIsPerDayAndCurrencyAndIsNotTheBookingRevenue() throws SQLException {
        UUID payment = UUID.randomUUID();
        fee(provider, payment, "149.90", "TRY", DURING);
        fee(provider, payment, "149.90", "TRY", DURING);
        fee(provider, UUID.randomUUID(), "100.00", "TRY", DURING.plusSeconds(60));
        fee(provider, UUID.randomUUID(), "9.00", "EUR", DURING);
        fee(provider, UUID.randomUUID(), "149.90", "TRY", LATER);
        fee(provider, UUID.randomUUID(), "149.90", "TRY", AFTER);
        watermark("MEMBERSHIP_PAYMENT", AFTER);

        Revenue revenue = report("ada", "membership-revenue", provider, Revenue.class);

        assertThat(revenue.days())
                .containsExactly(
                        new Day(LocalDate.parse("2026-12-10"), "EUR", 9.00, 1),
                        new Day(LocalDate.parse("2026-12-10"), "TRY", 249.90, 2),
                        new Day(LocalDate.parse("2026-12-20"), "TRY", 149.90, 1));
        assertThat(revenue.asOf()).isAfterOrEqualTo(AFTER);
        assertThat(report("ada", "revenue", provider, Revenue.class).days()).isEmpty();
    }

    /** Kabul ölçütü (step-15.7): sağlayıcı yalnızca kendi üyelerini ve gelirini görür, müşteri hiçbirini. */
    @Test
    void aProviderSeesOnlyItsOwn() throws SQLException {
        UUID orhan = subject("orhan");
        UUID zeynep = subject("zeynep");
        UUID orhansPlan = UUID.randomUUID();
        UUID zeynepsPlan = UUID.randomUUID();
        membership(orhan, orhansPlan, "ACTIVE", DURING, null, false);
        membership(zeynep, zeynepsPlan, "ACTIVE", DURING, null, false);
        fee(orhan, UUID.randomUUID(), "10.00", "TRY", DURING);
        fee(zeynep, UUID.randomUUID(), "77.00", "TRY", DURING);

        assertThat(report("orhan", "memberships", null, Report.class).plans())
                .extracting(PlanMembers::planId)
                .containsExactly(orhansPlan);
        assertThat(report("orhan", "membership-revenue", null, Revenue.class).days())
                .containsExactly(new Day(LocalDate.parse("2026-12-10"), "TRY", 10.00, 1));
        assertThat(report("ada", "memberships", null, Report.class).plans())
                .extracting(PlanMembers::planId)
                .contains(orhansPlan, zeynepsPlan);
        for (String path : List.of("memberships", "membership-revenue")) {
            refused("orhan", path, zeynep, "RPT-BUS-0001");
            refused("ayse", path, null, "PLT-SEC-0002");
        }
    }

    private static UUID subject(String username) {
        return ReservationKeycloak.subject(ReservationKeycloak.accessToken(username));
    }

    private <T> T report(String username, String path, @Nullable UUID of, Class<T> type) {
        return Objects.requireNonNull(request(username, path, of)
                .expectStatus()
                .isOk()
                .expectBody(type)
                .returnResult()
                .getResponseBody());
    }

    private void refused(String username, String path, @Nullable UUID of, String code) {
        request(username, path, of)
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.errorCode")
                .isEqualTo(code);
    }

    private RestTestClient.ResponseSpec request(String username, String path, @Nullable UUID of) {
        return client.get()
                .uri(uri -> {
                    uri.path("/api/v1/reports/" + path).queryParam("from", FROM).queryParam("to", TO);
                    return of == null
                            ? uri.build()
                            : uri.queryParam("providerId", of).build();
                })
                .headers(headers -> headers.setBearerAuth(ReservationKeycloak.accessToken(username)))
                .exchange();
    }

    private static void membership(
            UUID provider, UUID plan, String status, Instant start, @Nullable Instant end, boolean cancelRequested)
            throws SQLException {
        owner("INSERT INTO membership_current VALUES (" + uuid(provider) + ", " + uuid(UUID.randomUUID()) + ", "
                + uuid(plan) + ", '" + status + "', " + millis(start) + ", " + (end == null ? "NULL" : millis(end))
                + ", " + cancelRequested + ", 2, " + uuid(UUID.randomUUID()) + ")");
    }

    private static void fee(UUID provider, UUID payment, String amount, String currency, Instant at)
            throws SQLException {
        owner("INSERT INTO fact_membership_payment VALUES (" + uuid(provider) + ", " + millis(at) + ", " + uuid(payment)
                + ", " + uuid(UUID.randomUUID()) + ", 1, " + amount + ", '" + currency + "', "
                + uuid(UUID.randomUUID()) + ")");
    }

    private static void watermark(String source, Instant latest) throws SQLException {
        owner("INSERT INTO ingest_watermark (source, occurred_at) VALUES ('" + source + "', " + millis(latest) + ")");
    }

    private static String uuid(UUID id) {
        return "toUUID('" + id + "')";
    }

    private static String millis(Instant instant) {
        return "fromUnixTimestamp64Milli(" + instant.toEpochMilli() + ", 'UTC')";
    }

    private static void owner(String sql) throws SQLException {
        try (Connection connection = ReservationClickHouse.connect(ReservationClickHouse.OWNER);
                Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }
}
