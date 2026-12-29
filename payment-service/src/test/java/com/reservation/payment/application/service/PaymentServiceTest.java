package com.reservation.payment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.payment.application.port.out.PaymentEvents;
import com.reservation.payment.application.port.out.PaymentProvider;
import com.reservation.payment.application.port.out.PaymentRepository;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.payment.domain.StatusTotal;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class PaymentServiceTest {

    static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    static final UUID BOOKING = UUID.randomUUID();
    static final PaymentSubject SUBJECT = new PaymentSubject.Booking(BOOKING);
    static final UUID AYSE = UUID.randomUUID();
    /** Rezervasyonun sağlayıcısı (ADR-0057). */
    static final UUID ORHAN = UUID.randomUUID();

    static final Money PRICE = Money.of(new BigDecimal("750.00"), "TRY");
    static final Duration STALE_AFTER = Duration.ofMinutes(1);

    final Payments payments = new Payments();
    final Provider provider = new Provider();
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();
    final Transactions transactions = new Transactions();
    final Events events = new Events(transactions);
    final PaymentService service = new PaymentService(
            payments,
            provider,
            Clock.fixed(NOW, ZoneOffset.UTC),
            STALE_AFTER,
            new PaymentMetrics(openTelemetry),
            events,
            transactions);

    /** Günün toplamları (ADR-0087): gün UTC'de, yarım açık aralık; repository'nin yanıtı olduğu gibi döner. */
    @Test
    void dailyTotalsCoverTheUtcDay() {
        StatusTotal captured = new StatusTotal(PaymentStatus.CAPTURED, "TRY", 2, new BigDecimal("1200.00"));
        payments.totals = List.of(captured);

        List<StatusTotal> totals = service.dailyTotals(LocalDate.of(2026, 12, 23));

        assertThat(totals).containsExactly(captured);
        assertThat(payments.totalsFrom).isEqualTo(Instant.parse("2026-12-23T00:00:00Z"));
        assertThat(payments.totalsTo).isEqualTo(Instant.parse("2026-12-24T00:00:00Z"));
    }

    @Test
    void theMoneyIsCapturedAndRecorded() {
        Payment payment = service.pay(BOOKING, AYSE, ORHAN, PRICE, "card");

        assertThat(payment.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(payment.providerReference()).isEqualTo("ref-" + payment.id());
        assertThat(payment.providerId()).isEqualTo(ORHAN);
        assertThat(payments.findById(payment.id())).contains(payment);
        assertThat(provider.charged).containsExactly(payment.id());
        // Sağlayıcıya gitmeden önce PENDING yazılmıştı.
        assertThat(payments.history).containsExactly(PaymentStatus.PENDING, PaymentStatus.CAPTURED);
        // Sonuç yayınlanır (ADR-0074); PENDING yayınlanmaz.
        assertThat(events.published).containsExactly(payment);
    }

    @Test
    void aDeclineIsRecordedWithItsReason() {
        provider.decline = "INSUFFICIENT_FUNDS";

        Payment payment = service.pay(BOOKING, AYSE, ORHAN, PRICE, "card");

        assertThat(payment.status()).isEqualTo(PaymentStatus.DECLINED);
        assertThat(payment.declineReason()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(payments.findById(payment.id())).contains(payment);
    }

    /** Sağlayıcıya ulaşılamazsa para alınmadı: ödeme FAILED, rezervasyon yeni bir ödemeyle yeniden dener. */
    @Test
    void anUnreachableProviderFailsThePaymentAndAllowsAnother() {
        provider.unreachable = true;

        assertThatThrownBy(() -> service.pay(BOOKING, AYSE, ORHAN, PRICE, "card"))
                .isInstanceOf(ApiCallException.class);
        assertThat(payments.rows.values())
                .singleElement()
                .extracting(Payment::status)
                .isEqualTo(PaymentStatus.FAILED);

        provider.unreachable = false;
        assertThat(service.pay(BOOKING, AYSE, ORHAN, PRICE, "card").status()).isEqualTo(PaymentStatus.CAPTURED);
    }

    /** Olayla gelen istek (ADR-0074): para alınır, sonuç yayınlanır; anahtar ödemenin satırında. */
    @Test
    void aRequestedPaymentIsChargedAndPublished() {
        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        Payment payment = payments.findByRequestKey("key-1").orElseThrow();
        assertThat(payment.status()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(payment.subject()).isEqualTo(SUBJECT);
        assertThat(payment.requestKey()).isEqualTo("key-1");
        assertThat(payment.providerId()).isEqualTo(ORHAN);
        assertThat(provider.charged).containsExactly(payment.id());
        assertThat(events.published).containsExactly(payment);
    }

    @Test
    void aDeclinedRequestIsPublishedWithItsReason() {
        provider.decline = "INSUFFICIENT_FUNDS";

        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        assertThat(events.published).singleElement().satisfies(payment -> {
            assertThat(payment.status()).isEqualTo(PaymentStatus.DECLINED);
            assertThat(payment.declineReason()).isEqualTo("INSUFFICIENT_FUNDS");
        });
    }

    /** Sağlayıcıya ulaşılamadı: hata dinleyiciye dönmez (yeniden deneme ikinci ödeme açardı), FAILED yayınlanır. */
    @Test
    void anUnreachableProviderPublishesAFailedPayment() {
        provider.unreachable = true;

        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        assertThat(events.published).extracting(Payment::status).containsExactly(PaymentStatus.FAILED);
        // Para alınmadı: rezervasyon başka bir anahtarla yeniden ödenebilir.
        provider.unreachable = false;
        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-2");
        assertThat(events.published)
                .extracting(Payment::status)
                .containsExactly(PaymentStatus.FAILED, PaymentStatus.CAPTURED);
    }

    /** Olay en az bir kez gelir: aynı anahtar ikinci kez para almaz, sonucu yeniden yayınlar (ilki kaybolmuş olabilir). */
    @Test
    void aRepeatedRequestRepublishesItsResult() {
        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        assertThat(provider.charged).hasSize(1);
        assertThat(payments.rows).hasSize(1);
        assertThat(events.published).hasSize(2).allMatch(payment -> payment.status() == PaymentStatus.CAPTURED);
    }

    /**
     * Yeniden yayın aynı durum değişikliği (ADR-0082): aynı sürüm ve durumun değiştiği an, yayın anı değil. Okuma modeli
     * onu bir kez sayar; tekrar istek bir dakika sonra gelse de.
     */
    @Test
    void aRepublishedResultKeepsItsVersionAndItsMoment() {
        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");
        PaymentService later = new PaymentService(
                payments,
                provider,
                Clock.fixed(NOW.plusSeconds(60), ZoneOffset.UTC),
                STALE_AFTER,
                new PaymentMetrics(openTelemetry),
                events,
                transactions);

        later.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        assertThat(events.published).extracting(Payment::version).containsExactly(2L, 2L);
        assertThat(events.at).containsExactly(NOW, NOW);
    }

    /** Sürmekte olan ödemenin tekrarı beklenir: sonucunu isteğin kendisi ya da takılı ödeme işi yayınlar. */
    @Test
    void aRepeatedPendingRequestWaits() {
        Payment pending =
                Payment.pending(PaymentId.newId(NOW.toEpochMilli()), SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1", NOW);
        payments.insert(pending);

        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        assertThat(provider.charged).isEmpty();
        assertThat(events.published).isEmpty();
    }

    /** Aynı istek aynı anda iki kez: anahtarın tekil indeksi birini yazar, öbürü onun sonucunu yeniden yayınlar. */
    @Test
    void aConcurrentRepeatIsTheWinnersResult() {
        Payment winner = Payment.pending(
                        PaymentId.newId(NOW.toEpochMilli()), SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1", NOW)
                .captured("ref-winner", NOW);
        payments.beforeKeyedInsert = () -> payments.insert(winner);

        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        assertThat(provider.charged).isEmpty();
        assertThat(events.published).containsExactly(winner);
    }

    /** Rezervasyonun başka bir anahtarla etkin ödemesi var: ikinci ödeme açılmaz, hiçbir şey yayınlanmaz. */
    @Test
    void anotherActivePaymentSkipsTheRequest() {
        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-1");

        service.request(SUBJECT, AYSE, ORHAN, PRICE, "card", "key-2");

        assertThat(provider.charged).hasSize(1);
        assertThat(payments.findByRequestKey("key-2")).isEmpty();
        assertThat(events.published).hasSize(1);
    }

    /**
     * Üyelik dönemi (ADR-0104): aynı yoldan ödenir, dönemler birbirinin ödemesini engellemez. REST'te görünmez: iki uç nokta
     * rezervasyonun ödemesini okur ve iade eder.
     */
    @Test
    void eachMembershipPeriodIsChargedOnceAndStaysOutOfTheBookingApi() {
        UUID membership = UUID.randomUUID();
        PaymentSubject first = new PaymentSubject.MembershipPeriod(membership, 1);

        service.request(first, AYSE, ORHAN, PRICE, "card", "m:1:1");
        service.request(first, AYSE, ORHAN, PRICE, "card", "m:1:2");
        service.request(new PaymentSubject.MembershipPeriod(membership, 2), AYSE, ORHAN, PRICE, "card", "m:2:1");

        assertThat(events.published).extracting(Payment::requestKey).containsExactly("m:1:1", "m:2:1");
        PaymentId id = events.published.getFirst().id();
        assertThat(payments.findById(id).orElseThrow().subject()).isEqualTo(first);
        assertThatThrownBy(() -> service.get(id))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("PAY-BUS-0002"));
        assertThatThrownBy(() -> service.refund(id)).isInstanceOf(BusinessException.class);
        assertThat(provider.refunded).isEmpty();
    }

    @Test
    void aBookingWithAnActivePaymentIsNotChargedAgain() {
        service.pay(BOOKING, AYSE, ORHAN, PRICE, "card");

        assertThatThrownBy(() -> service.pay(BOOKING, AYSE, ORHAN, PRICE, "card"))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.code()).isEqualTo("PAY-BUS-0001");
                    assertThat(e.reason()).isEqualTo(BusinessException.Reason.CONFLICT);
                });
        assertThat(provider.charged).hasSize(1);
    }

    @Test
    void aDeclinedBookingCanBePaidAgain() {
        provider.decline = "CARD_DECLINED";
        service.pay(BOOKING, AYSE, ORHAN, PRICE, "card-declined");
        provider.decline = null;

        assertThat(service.pay(BOOKING, AYSE, ORHAN, PRICE, "card").status()).isEqualTo(PaymentStatus.CAPTURED);
    }

    @Test
    void aCapturedPaymentIsRefundedOnce() {
        Payment payment = service.pay(BOOKING, AYSE, ORHAN, PRICE, "card");

        Payment refunded = service.refund(payment.id());
        Payment again = service.refund(payment.id());

        assertThat(refunded.status()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(again).isEqualTo(refunded);
        assertThat(provider.refunded).containsExactly("ref-" + payment.id());
        assertThat(payments.findById(payment.id())).contains(refunded);
        // Tekrarlanan iade sonucu yeniden yayınlar (satılamadı olayı en az bir kez gelir).
        assertThat(events.published).containsExactly(payment, refunded, refunded);
    }

    @Test
    void aDeclinedPaymentIsNotRefunded() {
        provider.decline = "CARD_DECLINED";
        Payment payment = service.pay(BOOKING, AYSE, ORHAN, PRICE, "card");

        assertThatThrownBy(() -> service.refund(payment.id()))
                .isInstanceOfSatisfying(
                        BusinessException.class, e -> assertThat(e.code()).isEqualTo("PAY-BUS-0003"));
        assertThat(provider.refunded).isEmpty();
    }

    /** İade sağlayıcıya ulaşamazsa ödeme alınmış kalır; yeniden denenebilir. */
    @Test
    void anUnreachableRefundKeepsThePaymentCaptured() {
        Payment payment = service.pay(BOOKING, AYSE, ORHAN, PRICE, "card");
        provider.unreachable = true;

        assertThatThrownBy(() -> service.refund(payment.id())).isInstanceOf(ApiCallException.class);
        assertThat(service.get(payment.id()).status()).isEqualTo(PaymentStatus.CAPTURED);

        assertThat(service.get(payment.id()).version())
                .as("alındı 2, iade yazıldı 3, geri alındı 4")
                .isEqualTo(4);

        provider.unreachable = false;
        assertThat(service.refund(payment.id())).satisfies(refunded -> {
            assertThat(refunded.status()).isEqualTo(PaymentStatus.REFUNDED);
            assertThat(refunded.version()).isEqualTo(5);
        });
    }

    /** Okumayla yazma arasında başka bir istek iade ettiyse onun sonucu döner; sağlayıcıya ikinci kez gidilmez. */
    @Test
    void aRefundThatLosesTheRaceReturnsTheWinner() {
        Payment payment = service.pay(BOOKING, AYSE, ORHAN, PRICE, "card");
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
        return stuck(age, method, UUID.randomUUID());
    }

    /** Sağlayıcıya gidip yanıtı yazılamamış (takılı) ödeme. */
    private Payment stuck(Duration age, String method, UUID booking) {
        Payment pending = Payment.pending(
                PaymentId.newId(NOW.toEpochMilli()),
                new PaymentSubject.Booking(booking),
                AYSE,
                ORHAN,
                PRICE,
                method,
                null,
                NOW.minus(age));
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
        UUID booking = UUID.randomUUID();
        Payment pending = stuck(Duration.ofMinutes(2), "card", booking);

        service.settleStalePayments();

        assertThat(service.get(pending.id()).status()).isEqualTo(PaymentStatus.FAILED);
        assertThat(service.pay(booking, AYSE, ORHAN, PRICE, "card").status()).isEqualTo(PaymentStatus.CAPTURED);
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
        assertThatThrownBy(() -> service.pay(BOOKING, AYSE, ORHAN, PRICE, "card"))
                .isInstanceOf(ApiCallException.class);
        provider.unreachable = false;
        Payment second = service.pay(BOOKING, AYSE, ORHAN, PRICE, "card");
        service.pay(UUID.randomUUID(), AYSE, ORHAN, PRICE, "card");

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

        @Nullable
        Runnable beforeKeyedInsert;

        @Override
        public Optional<Payment> findByRequestKey(String requestKey) {
            return rows.values().stream()
                    .filter(row -> requestKey.equals(row.requestKey()))
                    .findFirst();
        }

        @Override
        public boolean insert(Payment payment) {
            Runnable hook = beforeKeyedInsert;
            if (hook != null && payment.requestKey() != null) {
                beforeKeyedInsert = null;
                hook.run();
            }
            boolean conflicts = rows.values().stream()
                    .anyMatch(row -> (row.subject().equals(payment.subject())
                                    && row.status().isActive())
                            || (payment.requestKey() != null
                                    && payment.requestKey().equals(row.requestKey())));
            if (conflicts) {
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
            if (current == null || current.status() != expected || current.version() != next.version() - 1) {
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
                    .filter(row -> row.subject().equals(new PaymentSubject.Booking(bookingId)))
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

        @Nullable
        Instant totalsFrom;

        @Nullable
        Instant totalsTo;

        List<StatusTotal> totals = List.of();

        @Override
        public List<StatusTotal> totalsSettledBetween(Instant from, Instant to) {
            totalsFrom = from;
            totalsTo = to;
            return totals;
        }
    }

    /** Yayınlanan sonuçlar, sırayla. */
    static class Events implements PaymentEvents {

        final List<Payment> published = new ArrayList<>();
        final List<Instant> at = new ArrayList<>();
        private final Transactions transactions;

        Events(Transactions transactions) {
            this.transactions = transactions;
        }

        @Override
        public void publish(Payment payment, Instant occurredAt) {
            transactions.requireActive();
            published.add(payment);
            at.add(occurredAt);
        }
    }

    /**
     * İşlemin sahtesi: geri alamaz, yalnızca içinde olunup olunmadığını bilir. Olay, gerçek outbox gibi (ADR-0075)
     * işlem dışında yazılırsa reddedilir.
     */
    static final class Transactions implements TransactionOperations {

        private boolean active;

        @Override
        public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
            active = true;
            try {
                return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
                active = false;
            }
        }

        void requireActive() {
            if (!active) {
                throw new IllegalStateException("olay işlem dışında yazıldı");
            }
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
    /** İş sayacı (ADR-0061): sonuç ve reddin nedeni; tekrarlanan iade sayılmaz. */
    @Test
    void paymentsAreCountedByResultAndReason() {
        Payment captured = service.pay(UUID.randomUUID(), AYSE, ORHAN, PRICE, "card");
        service.refund(captured.id());
        service.refund(captured.id());
        provider.decline = "INSUFFICIENT_FUNDS";
        service.pay(UUID.randomUUID(), AYSE, ORHAN, PRICE, "card");
        provider.decline = null;
        provider.unreachable = true;
        assertThatThrownBy(() -> service.pay(UUID.randomUUID(), AYSE, ORHAN, PRICE, "card"))
                .isInstanceOf(ApiCallException.class);
        provider.unreachable = false;

        assertThat(counted("captured", PaymentMetrics.NO_REASON)).isEqualTo(1);
        assertThat(counted("refunded", PaymentMetrics.NO_REASON)).isEqualTo(1);
        assertThat(counted("declined", "INSUFFICIENT_FUNDS")).isEqualTo(1);
        assertThat(counted("failed", PaymentMetrics.NO_REASON)).isEqualTo(1);
    }

    long counted(String result, String reason) {
        Attributes expected = Attributes.of(PaymentMetrics.RESULT, result, PaymentMetrics.REASON, reason);
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(PaymentMetrics.INSTRUMENT))
                .flatMap(metric -> metric.getLongSumData().getPoints().stream())
                .filter(point -> point.getAttributes().equals(expected))
                .mapToLong(point -> point.getValue())
                .sum();
    }
}
