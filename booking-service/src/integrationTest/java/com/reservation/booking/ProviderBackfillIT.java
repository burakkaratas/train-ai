package com.reservation.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.in.ProviderBackfill;
import com.reservation.booking.domain.BookingId;
import com.reservation.platform.scheduling.ScheduledJobs;
import com.reservation.platform.test.ReservationKeycloak;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Eski rezervasyonların sağlayıcısı, uçtan uca (ADR-0057): gerçek sunucu, Keycloak, PostgreSQL; inventory ve payment
 * sahte ({@link FakeInventory}, {@link FakePayment}). Eski satırlar step-05.15'ten önceki biçimde, sağlayıcısız yazılır;
 * istek ağdan, servisin token'ıyla geçer.
 */
@SpringBootTest(webEnvironment = WebEnvironment.DEFINED_PORT)
@Import({FakeInventory.class, FakePayment.class})
class ProviderBackfillIT {

    private static final int PORT = freePort();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
        registry.add("server.port", () -> PORT);
        registry.add("spring.http.serviceclient.inventory.base-url", () -> "http://localhost:" + PORT);
        registry.add("spring.http.serviceclient.payment.base-url", () -> "http://localhost:" + PORT);
    }

    @Autowired
    ProviderBackfill backfill;

    @Autowired
    FakeInventory.Holds inventory;

    @Autowired
    FakePayment.Ledger payments;

    @Autowired
    JdbcClient jdbc;

    final UUID customer = UUID.randomUUID();
    final UUID orhan = UUID.randomUUID();
    final UUID zeynep = UUID.randomUUID();

    /**
     * Kapanmış eski rezervasyonlar etkinliğin sağlayıcısını ya da kaynağın sahibini alır, ödemeleri de; ödeme bekleyen
     * beklenir. İkinci tur bir şey yazmaz, inventory'ye de gitmez.
     */
    @Test
    void oldBookingsGetTheProviderOfTheirPlace() {
        UUID event = UUID.randomUUID();
        UUID room = UUID.randomUUID();
        inventory.provider(event, orhan);
        inventory.provider(room, zeynep);
        UUID expired = old("SLOT", event, null, null, "EXPIRED", null);
        UUID confirmed = old("QUANTITY", event, "SAHA", null, "CONFIRMED", UUID.randomUUID());
        UUID failed = old("RANGE", null, null, room, "FAILED", UUID.randomUUID());
        UUID pending = old("SLOT", event, null, null, "PENDING_PAYMENT", null);

        backfill.fillProviders();

        assertThat(provider(expired)).isEqualTo(orhan);
        assertThat(provider(confirmed)).isEqualTo(orhan);
        assertThat(provider(failed)).isEqualTo(zeynep);
        assertThat(provider(pending)).isNull();
        assertThat(payments.assignedProviders(expired)).containsExactly(orhan);
        assertThat(payments.assignedProviders(confirmed)).containsExactly(orhan);
        assertThat(payments.assignedProviders(failed)).containsExactly(zeynep);
        assertThat(payments.assignedProviders(pending)).isEmpty();
        // Aynı etkinliğin iki rezervasyonu: bir kez soruldu.
        assertThat(inventory.placeCalls(event)).isEqualTo(1);

        backfill.fillProviders();
        assertThat(inventory.placeCalls(event)).isEqualTo(1);
        assertThat(payments.assignedProviders(expired)).containsExactly(orhan);
    }

    /** Yeri inventory'de olmayan rezervasyon boş kalır; ödemesine de bir şey gitmez. */
    @Test
    void aBookingWhosePlaceIsGoneStaysEmpty() {
        UUID gone = UUID.randomUUID();
        UUID orphan = old("SLOT", gone, null, null, "EXPIRED", null);

        backfill.fillProviders();

        assertThat(provider(orphan)).isNull();
        assertThat(inventory.placeCalls(gone)).isEqualTo(1);
        assertThat(payments.assignedProviders(orphan)).isEmpty();
    }

    /** İş tekrarlayan, cluster'da tek kopyada; aralığı yapılandırmadan (varsayılan bir saat). */
    @Test
    void theJobRunsEveryHour() {
        // JDBC JobStore'un tablosundan (ADR-0044): tetik kalıcı, her kopya aynı satırı görür.
        assertThat(jdbc.sql("""
                                select repeat_interval from qrtz_simple_triggers
                                 where trigger_name = 'provider-backfill' and trigger_group = ?""")
                        .param(ScheduledJobs.RECURRING)
                        .query(Long.class)
                        .single())
                .isEqualTo(3_600_000L);
    }

    /** step-05.15'ten önceki biçimde bir rezervasyon: {@code provider_id} yok. */
    private UUID old(
            String kind,
            @Nullable UUID event,
            @Nullable String section,
            @Nullable UUID resource,
            String status,
            @Nullable UUID payment) {
        UUID id = BookingId.newId(Instant.now().toEpochMilli()).value();
        UUID hold = UUID.randomUUID();
        jdbc.sql("insert into booking_hold (hold_id, booking_id) values (?, ?)")
                .params(hold, id)
                .update();
        jdbc.sql("""
                        insert into booking (id, customer_id, kind, hold_id, event_id, section, resource_id, price_amount,
                                             price_currency, status, expires_at, created_at, payment_id)
                        values (:id, :customer, :kind, :hold, cast(:event as uuid), cast(:section as varchar),
                                cast(:resource as uuid), 100.00, 'TRY', :status, now() + interval '10 minutes', now(),
                                cast(:payment as uuid))""")
                .param("id", id)
                .param("customer", customer)
                .param("kind", kind)
                .param("hold", hold)
                .param("event", event)
                .param("section", section)
                .param("resource", resource)
                .param("status", status)
                .param("payment", payment)
                .update();
        return id;
    }

    private @Nullable UUID provider(UUID booking) {
        return jdbc.sql("select provider_id from booking where id = ?")
                .param(booking)
                .query((rs, row) -> rs.getObject(1, UUID.class))
                .list()
                .getFirst();
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
