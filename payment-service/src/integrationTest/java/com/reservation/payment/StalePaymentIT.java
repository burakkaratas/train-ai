package com.reservation.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.payment.application.port.out.PaymentProvider;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.PaymentId;
import com.reservation.platform.test.ReservationKeycloak;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Takılı ödeme (ADR-0044, ADR-0047): servis {@code PENDING} yazıp sağlayıcının yanıtını yazamadan durmuş gibi. Quartz
 * işi gerçekten çalışır (bu testte 200 ms aralıkla), ödemenin sonucunu sağlayıcıya sorar ve kapatır.
 */
@SpringBootTest(properties = {"payment.pending.check-interval=200ms", "payment.pending.stale-after=1s"})
class StalePaymentIT {

    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final Money PRICE = Money.of(new BigDecimal("750.00"), "TRY");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        ReservationKeycloak.registerIssuer(registry);
    }

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PaymentProvider provider;

    /** Yanıtı kaybolmuş ödeme: tabloda PENDING, bir dakika önce açılmış. */
    private PaymentId stuck(String method) {
        PaymentId id = PaymentId.newId(Instant.now().toEpochMilli());
        jdbc.sql("""
                        insert into payment (id, booking_id, customer_id, provider_id, amount, currency, method, status,
                                             created_at, updated_at)
                        values (:id, :booking, :customer, :provider, 750.00, 'TRY', :method, 'PENDING', :at, :at)""")
                .param("id", id.value())
                .param("booking", UUID.randomUUID())
                .param("customer", UUID.randomUUID())
                .param("provider", UUID.randomUUID())
                .param("method", method)
                .param("at", Instant.now().minus(Duration.ofMinutes(1)).atOffset(ZoneOffset.UTC))
                .update();
        return id;
    }

    private String awaitSettled(PaymentId id) throws InterruptedException {
        Instant deadline = Instant.now().plus(WAIT);
        while (Instant.now().isBefore(deadline)) {
            String status = status(id);
            if (!status.equals("PENDING")) {
                return status;
            }
            Thread.sleep(100);
        }
        return status(id);
    }

    private String status(PaymentId id) {
        return jdbc.sql("select status from payment where id = :id")
                .param("id", id.value())
                .query((rs, row) -> Objects.requireNonNull(rs.getString(1)))
                .single();
    }

    /** Sağlayıcı parayı almıştı: ödeme CAPTURED, sağlayıcının işlemiyle. */
    @Test
    void aPaymentTheProviderCapturedIsCaptured() throws InterruptedException {
        PaymentId id = stuck("card");
        provider.charge(id, PRICE, "card");

        assertThat(awaitSettled(id)).isEqualTo("CAPTURED");
        assertThat(jdbc.sql("select provider_reference from payment where id = :id")
                        .param("id", id.value())
                        .query((rs, row) -> Objects.requireNonNull(rs.getString(1)))
                        .single())
                .isEqualTo("sim_" + id.value());
    }

    /** Sağlayıcı ödemeyi hiç görmedi: para alınmadı, ödeme FAILED. */
    @Test
    void aPaymentTheProviderNeverSawFails() throws InterruptedException {
        PaymentId id = stuck("card");

        assertThat(awaitSettled(id)).isEqualTo("FAILED");
    }
}
