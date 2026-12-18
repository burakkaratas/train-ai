package com.reservation.payment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.payment.application.port.out.PaymentProvider;
import com.reservation.payment.application.port.out.PaymentRepository;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class PaymentServiceTest {

    static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    static final UUID BOOKING = UUID.randomUUID();
    static final UUID AYSE = UUID.randomUUID();
    static final Money PRICE = Money.of(new BigDecimal("750.00"), "TRY");
    static final Duration STALE_AFTER = Duration.ofMinutes(1);

    final Payments payments = new Payments();
    final Provider provider = new Provider();
    final PaymentService service =
            new PaymentService(payments, provider, Clock.fixed(NOW, ZoneOffset.UTC), STALE_AFTER);

    @Test
    void theMoneyIsCapturedAndRecorded() {
        Payment payment = service.pay(BOOKING, AYSE, PRICE, "card");

        assertThat(payment.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(payment.providerReference()).isEqualTo("ref-" + payment.id());
        assertThat(payments.findById(payment.id())).contains(payment);
        assertThat(provider.charged).containsExactly(payment.id());
        // Sağlayıcıya gitmeden önce PENDING yazılmıştı.
        assertThat(payments.history).containsExactly(PaymentStatus.PENDING, PaymentStatus.CAPTURED);
    }

    @Test
    void aDeclineIsRecordedWithItsReason() {
        provider.decline = "INSUFFICIENT_FUNDS";

        Payment payment = service.pay(BOOKING, AYSE, PRICE, "card");

        assertThat(payment.status()).isEqualTo(PaymentStatus.DECLINED);
        assertThat(payment.declineReason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(payments.findById(payment.id())).contains(payment);
    }

    /** Sağlayıcıya ulaşılamazsa para alınmadı: ödeme FAILED, rezervasyon yeni bir ödemeyle yeniden dener. */
    @Test
    void anUnreachableProviderFailsThePaymentAndAllowsAnother() {
        provider.unreachable = true;

        assertThatThrownBy(() -> service.pay(BOOKING, AYSE, PRICE, "card")).isInstanceOf(ApiCallException.class);
        assertThat(payments.rows.values())
                .singleElement()
                .extracting(Payment::status)
                .isEqualTo(PaymentStatus.FAILED);

        provider.unreachable = false;
        assertThat(service.pay(BOOKING, AYSE, PRICE, "card").status()).isEqualTo(PaymentStatus.CAPTURED);
    }

    @Test
    void aBookingWithAnActivePaymentIsNotChargedAgain() {
        service.pay(BOOKING, AYSE, PRICE, "card");

        assertThatThrownBy(() -> service.pay(BOOKING, AYSE, PRICE, "card"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("PAY-BUS-0001");
                    assertThat(e.reason()).isEqualTo(BusinessException.Reason.CONFLICT);
                });
        assertThat(provider.charged).hasSize(1);
    }

    @Test
    void aDeclinedBookingCanBePaidAgain() {
        provider.decline = "CARD_DECLINED";
        service.pay(BOOKING, AYSE, PRICE, "card-declined");
        provider.decline = null;

        assertThat(service.pay(BOOKING, AYSE, PRICE, "card").status()).isEqualTo(PaymentStatus.CAPTURED);
    }

    @Test
    void aCapturedPaymentIsRefundedOnce() {
        Payment payment = service.pay(BOOKING, AYSE, PRICE, "card");

        Payment refunded = service.refund(payment.id());
        Payment again = service.refund(payment.id());

        assertThat(refunded.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(again).isEqualTo(refunded);
        assertThat(provider.refunded).containsExactly("ref-" + payment.id());
        assertThat(payments.findById(payment.id())).contains(refunded);
    }

    @Test
    void aDeclinedPaymentIsNotRefunded() {
        provider.decline = "CARD_DECLINED";
        Payment payment = service.pay(BOOKING, AYSE, PRICE, "card");

        assertThatThrownBy(() -> service.refund(payment.id()))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("PAY-BUS-0003"));
        assertThat(provider.refunded).isEmpty();
    }

    /** İade sağlayıcıya ulaşamazsa ödeme alınmış kalır; yeniden denenebilir. */
    @Test
    void anUnreachableRefundKeepsThePaymentCaptured() {
        Payment payment = service.pay(BOOKING, AYSE, PRICE, "card");
        provider.unreachable = true;

        assertThatThrownBy(() -> service.refund(payment.id())).isInstanceOf(ApiCallException.class);
        assertThat(service.get(payment.id()).status()).isEqualTo(PaymentStatus.CAPTURED);

        provider.unreachable = false;
        assertThat(service.refund(payment.id()).status()).isEqualTo(PaymentStatus.REFUNDED);
    }

    /** Okumayla yazma arasında başka bir istek iade ettiyse onun sonucu döner; sağlayıcıya ikinci kez gidilmez. */
    @Test
    void aRefundThatLosesTheRaceReturnsTheWinner() {
        Payment payment = service.pay(BOOKING, AYSE, PRICE, "card");
        payments.beforeUpdate = () -> {
            payments.beforeUpdate = null;
            payments.rows.put(payment.id(), payment.refunded(NOW));
        };

        assertThat(service.refund(payment.id()).status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(provider.refunded).isEmpty();
    }

    @Test
    void anUnknownPaymentIsNotFound() {
        PaymentId unknown = new PaymentId(UUID.randomUUID());

        assertThatThrownBy(() -> service.get(unknown)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo("PAY-BUS-0002");
            assertThat(e.reason()).isEqualTo(BusinessException.Reason.NOT_FOUND);
        });
        assertThatThrownBy(() -> service.refund(unknown))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("PAY-BUS-0002"));
    }

    /** Sağlayıcıya gitmiş ama yanıtı yazılamamış ödeme: {@code PENDING}, {@code age} önce açılmış. */
    private Payment stuck(Duration age, String method) {
        Payment pending = Payment.pending(
                PaymentId.newId(NOW.toEpochMilli()), UUID.randomUUID(), AYSE, PRICE, method, NOW.minus(age));
        payments.rows.put(pending.id(), pending);
        return pending;
    }

    /** Sağlayıcı parayı almıştı: ödeme sağlayıcının işlemiyle CAPTURED olur, iade edilebilir. */
    @Test
    void aStuckPaymentTheProviderCapturedIsCaptured() {
        Payment pending = stuck(Duration.ofMinutes(2), "card");
        provider.charge(pending.id(), PRICE, "card");

        assertThat(service.settleStalePayments()).isEqualTo(1);

        Payment settled = service.get(pending.id());
        assertThat(settled.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(settled.providerReference()).isEqualTo("ref-" + pending.id());
        assertThat(settled.updatedAt()).isEqualTo(NOW);
    }

    @Test
    void aStuckPaymentTheProviderDeclinedIsDeclined() {
        Payment pending = stuck(Duration.ofMinutes(2), "card");
        provider.decline = "CARD_DECLINED";
        provider.charge(pending.id(), PRICE, "card");

        service.settleStalePayments();

        assertThat(service.get(pending.id()).status()).isEqualTo(PaymentStatus.DECLINED);
        assertThat(service.get(pending.id()).declineReason()).isEqualTo("CARD_DECLINED");
    }

    /** Sağlayıcı ödemeyi hiç görmedi: para alınmadı, FAILED; rezervasyon yeni bir ödeme açabilir. */
    @Test
    void aStuckPaymentTheProviderNeverSawFails() {
        Payment pending = stuck(Duration.ofMinutes(2), "card");

        service.settleStalePayments();

        assertThat(service.get(pending.id()).status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(service.pay(pending.bookingId(), AYSE, PRICE, "card").status())
                .isEqualTo(PaymentStatus.CAPTURED);
    }

    /** Henüz eskimemiş PENDING sürmekte olan bir istektir: sağlayıcıya sorulmaz, dokunulmaz. */
    @Test
    void aRecentPendingPaymentIsLeftAlone() {
        Payment pending = stuck(STALE_AFTER.minusSeconds(1), "card");

        assertThat(service.settleStalePayments()).isZero();

        assertThat(service.get(pending.id()).status()).isEqualTo(PaymentStatus.PENDING);
    }

    /** Bu arada isteğin kendisi ödemeyi kapattıysa iş onun sonucunun üstüne yazmaz ve saymaz. */
    @Test
    void aPaymentClosedMeanwhileIsNotOverwritten() {
        Payment pending = stuck(Duration.ofMinutes(2), "card");
        Payment captured = pending.captured("ref-request", NOW);
        payments.beforeUpdate = () -> payments.rows.put(pending.id(), captured);

        assertThat(service.settleStalePayments()).isZero();

        assertThat(service.get(pending.id())).isEqualTo(captured);
    }

    @Test
    void theBookingsPaymentsAreListedInOrder() {
        provider.unreachable = true;
        assertThatThrownBy(() -> service.pay(BOOKING, AYSE, PRICE, "card")).isInstanceOf(ApiCallException.class);
        provider.unreachable = false;
        Payment second = service.pay(BOOKING, AYSE, PRICE, "card");
        service.pay(UUID.randomUUID(), AYSE, PRICE, "card");

        assertThat(service.listByBooking(BOOKING))
                .extracting(Payment::status)
                .containsExactly(PaymentStatus.FAILED, PaymentStatus.CAPTURED);
        assertThat(service.listByBooking(BOOKING).getLast()).isEqualTo(second);
        assertThat(service.listByBooking(UUID.randomUUID())).isEmpty();
    }

    /** Bellekte: tablonun kısmi tekil indeksi ve koşullu güncellemesi gibi davranır. */
    static class Payments implements PaymentRepository {

        final Map<PaymentId, Payment> rows = new LinkedHashMap<>();
        final List<PaymentStatus> history = new ArrayList<>();

        @Nullable
        Runnable beforeUpdate;

        @Override
        public boolean insert(Payment payment) {
            boolean active = rows.values().stream()
                    .anyMatch(row -> row.bookingId().equals(payment.bookingId())
                            && row.status().isActive());
            if (active) {
                return false;
            }
            rows.put(payment.id(), payment);
            history.add(payment.status());
            return true;
        }

        @Override
        public boolean update(Payment next, PaymentStatus expected) {
            Runnable hook = beforeUpdate;
            if (hook != null) {
                hook.run();
            }
            Payment current = rows.get(next.id());
            if (current == null || current.status() != expected) {
                return false;
            }
            rows.put(next.id(), next);
            history.add(next.status());
            return true;
        }

        @Override
        public Optional<Payment> findById(PaymentId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public List<Payment> findByBooking(UUID bookingId) {
            return rows.values().stream()
                    .filter(row -> row.bookingId().equals(bookingId))
                    .toList();
        }

        @Override
        public List<Payment> findPendingCreatedBefore(Instant cutoff, int limit) {
            return rows.values().stream()
                    .filter(row -> row.status() == PaymentStatus.PENDING
                            && row.createdAt().isBefore(cutoff))
                    .limit(limit)
                    .toList();
        }
    }

    static class Provider implements PaymentProvider {

        final List<PaymentId> charged = new ArrayList<>();
        final List<String> refunded = new ArrayList<>();
        final Map<PaymentId, Charge> seen = new LinkedHashMap<>();

        @Nullable
        String decline;

        boolean unreachable;

        @Override
        public Charge charge(PaymentId payment, Money amount, String method) {
            if (unreachable) {
                throw new ApiCallException("PAY-API-0001", (Throwable) null);
            }
            charged.add(payment);
            String reason = decline;
            Charge charge = reason == null ? new Captured("ref-" + payment) : new Declined(reason);
            seen.put(payment, charge);
            return charge;
        }

        @Override
        public Optional<Charge> lookup(PaymentId payment) {
            if (unreachable) {
                throw new ApiCallException("PAY-API-0001", (Throwable) null);
            }
            return Optional.ofNullable(seen.get(payment));
        }

        @Override
        public void refund(String reference, Money amount) {
            if (unreachable) {
                throw new ApiCallException("PAY-API-0001", (Throwable) null);
            }
            refunded.add(reference);
        }
    }
}
