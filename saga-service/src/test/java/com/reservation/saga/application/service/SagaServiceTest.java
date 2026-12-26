package com.reservation.saga.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.saga.application.port.out.SagaCommands;
import com.reservation.saga.application.port.out.SagaRepository;
import com.reservation.saga.domain.Allocation;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Command;
import com.reservation.saga.domain.Reply;
import com.reservation.saga.domain.Saga;
import com.reservation.saga.domain.SagaStatus;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.metrics.data.LongPointData;
import io.opentelemetry.sdk.metrics.data.MetricData;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Orkestratörün use case'leri (ADR-0076, iptal ADR-0094): her adımda satır, günlük ve komut birlikte; tekrar ve yarış
 * zararsız.
 */
class SagaServiceTest {

    static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");
    static final Duration TIMEOUT = Duration.ofSeconds(30);
    static final UUID PAYMENT = UUID.randomUUID();

    final Repository repository = new Repository();
    final Commands commands = new Commands();
    final MovableClock clock = new MovableClock();
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final SagaService service = new SagaService(
            repository,
            commands,
            TransactionOperations.withoutTransaction(),
            new SagaMetrics(OpenTelemetrySdk.builder()
                    .setMeterProvider(SdkMeterProvider.builder()
                            .registerMetricReader(reader)
                            .build())
                    .build()),
            new SagaProperties(TIMEOUT),
            clock);

    final BookingSnapshot booking = booking("key-1");

    static BookingSnapshot booking(String key) {
        return new BookingSnapshot(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                new BigDecimal("480.00"),
                "TRY",
                "card",
                key,
                new Allocation.Quantity(UUID.randomUUID(), "FLOOR", UUID.randomUUID()));
    }

    /** İptal isteğinin görüntüsü: yöntem yok, anahtar rezervasyondan ve sürümünden. */
    static BookingSnapshot cancellation(BookingSnapshot booking, int version) {
        return new BookingSnapshot(
                booking.bookingId(),
                booking.customerId(),
                booking.providerId(),
                booking.amount(),
                booking.currency(),
                null,
                "cancel:" + booking.bookingId() + ":" + version,
                booking.allocation());
    }

    Saga saga() {
        return repository
                .findActive(booking.bookingId())
                .or(() -> repository.rows.values().stream()
                        .filter(saga -> saga.booking().bookingId().equals(booking.bookingId()))
                        .reduce((_, last) -> last))
                .orElseThrow();
    }

    @Test
    void aPaymentRequestStartsASagaAndCharges() {
        service.start(booking);

        assertThat(saga().status()).isEqualTo(SagaStatus.CHARGING);
        assertThat(commands.sent).containsExactly(new Command.Charge(booking));
        assertThat(repository.steps).containsExactly("- CHARGING Charge");
        assertThat(counted(SagaMetrics.SAGAS, SagaMetrics.OUTCOME, "started")).isEqualTo(1);
    }

    /** Aynı istek iki kez geldi (en az bir kez teslim): ikinci saga açılmaz, komut ikinci kez gitmez. */
    @Test
    void aRepeatedRequestStartsNothing() {
        service.start(booking);
        service.start(booking);

        assertThat(repository.rows).hasSize(1);
        assertThat(commands.sent).hasSize(1);
        assertThat(counted(SagaMetrics.SAGAS, SagaMetrics.OUTCOME, "started")).isEqualTo(1);
    }

    @Test
    void repliesDriveTheSagaToItsEnd() {
        service.start(booking);
        clock.now = NOW.plusSeconds(1);
        service.reply(booking.bookingId(), new Reply.Captured(PAYMENT));
        service.reply(booking.bookingId(), new Reply.Sold(PAYMENT));

        assertThat(saga().status()).isEqualTo(SagaStatus.CONFIRMED);
        assertThat(commands.sent)
                .containsExactly(
                        new Command.Charge(booking),
                        new Command.ConfirmSale(booking, PAYMENT),
                        new Command.ConfirmBooking(PAYMENT));
        assertThat(repository.steps)
                .containsExactly(
                        "- CHARGING Charge",
                        "CHARGING CONFIRMING_SALE ConfirmSale",
                        "CONFIRMING_SALE CONFIRMED ConfirmBooking");
        assertThat(counted(SagaMetrics.SAGAS, SagaMetrics.OUTCOME, "confirmed")).isEqualTo(1);
    }

    /** İptal saga'sı (ADR-0094): aynı rezervasyona, ödeme saga'sı bittikten sonra; geri al, iade et, iptal et. */
    @Test
    void aCancellationRequestStartsASagaAndReleasesTheSale() {
        service.start(booking);
        service.reply(booking.bookingId(), new Reply.Captured(PAYMENT));
        service.reply(booking.bookingId(), new Reply.Sold(PAYMENT));
        commands.sent.clear();
        BookingSnapshot cancellation = cancellation(booking, 3);

        service.startCancellation(cancellation, PAYMENT, "CUSTOMER");
        service.startCancellation(cancellation, PAYMENT, "CUSTOMER");
        service.reply(booking.bookingId(), new Reply.Released(PAYMENT));
        service.reply(booking.bookingId(), new Reply.Refunded(PAYMENT));

        assertThat(repository.rows).hasSize(2);
        assertThat(saga().status()).isEqualTo(SagaStatus.CANCELLED);
        assertThat(saga().cancellation()).isEqualTo("CUSTOMER");
        assertThat(commands.sent)
                .containsExactly(
                        new Command.ReleaseSale(cancellation, PAYMENT, "CUSTOMER"),
                        new Command.Refund(PAYMENT),
                        new Command.CancelBooking(PAYMENT));
        assertThat(repository.steps)
                .containsSequence(
                        "- RELEASING_SALE ReleaseSale",
                        "RELEASING_SALE REFUNDING_CANCELLATION Refund",
                        "REFUNDING_CANCELLATION CANCELLED CancelBooking");
        assertThat(counted(SagaMetrics.SAGAS, SagaMetrics.OUTCOME, "cancellation_started"))
                .isEqualTo(1);
        assertThat(counted(SagaMetrics.SAGAS, SagaMetrics.OUTCOME, "cancelled")).isEqualTo(1);
    }

    /** inventory geri almayı reddetti: iade yok, booking'e KEEP; saga CANCEL_REJECTED. */
    @Test
    void aRejectedReleaseKeepsTheBooking() {
        service.startCancellation(cancellation(booking, 3), PAYMENT, "CUSTOMER");
        service.reply(booking.bookingId(), new Reply.ReleaseRejected(PAYMENT, "INV-BUS-0021"));

        assertThat(saga().status()).isEqualTo(SagaStatus.CANCEL_REJECTED);
        assertThat(saga().failure()).isEqualTo("INV-BUS-0021");
        assertThat(commands.sent).last().isEqualTo(new Command.KeepBooking("INV-BUS-0021"));
        assertThat(counted(SagaMetrics.SAGAS, SagaMetrics.OUTCOME, "cancel_rejected"))
                .isEqualTo(1);
    }

    /** Tekrar gelen yanıt, etkin saga'sı olmayan rezervasyon: atlanır, komut yok. */
    @Test
    void anUnexpectedReplyIsSkipped() {
        service.start(booking);
        service.reply(booking.bookingId(), new Reply.Captured(PAYMENT));

        service.reply(booking.bookingId(), new Reply.Captured(PAYMENT));
        service.reply(UUID.randomUUID(), new Reply.Captured(PAYMENT));

        assertThat(commands.sent).hasSize(2);
        assertThat(counted(SagaMetrics.SAGAS, SagaMetrics.OUTCOME, "confirmed")).isZero();
    }

    /**
     * Okuma ile yazma arasında başkası yazdı (başka bir pod aynı yanıtı işledi): bu yazma tutmaz, komut gitmez; güncel
     * hale göre yeniden karar verilir, yanıt artık beklenmiyor.
     */
    @Test
    void aConcurrentWriterWinsAndTheReplyIsDecidedAgain() {
        service.start(booking);
        repository.beforeUpdate = () -> {
            Saga current = saga();
            repository.rows.put(
                    current.id(),
                    current.on(new Reply.Captured(PAYMENT), NOW, TIMEOUT)
                            .orElseThrow()
                            .saga());
        };

        service.reply(booking.bookingId(), new Reply.Captured(PAYMENT));

        assertThat(saga().status()).isEqualTo(SagaStatus.CONFIRMING_SALE);
        assertThat(commands.sent).containsExactly(new Command.Charge(booking));
    }

    /**
     * Yanıtla aynı anda zaman aşımı komutu yeniden gönderdi (sürüm arttı, adım aynı): yanıt güncel hale göre yeniden
     * işlenir ve saga ilerler.
     */
    @Test
    void aReplyRacingAResendIsAppliedToTheFreshSaga() {
        service.start(booking);
        commands.sent.clear();
        repository.beforeUpdate = () -> {
            Saga current = saga();
            repository.rows.put(
                    current.id(), current.retried(NOW, TIMEOUT).orElseThrow().saga());
        };

        service.reply(booking.bookingId(), new Reply.Captured(PAYMENT));

        assertThat(saga().status()).isEqualTo(SagaStatus.CONFIRMING_SALE);
        assertThat(saga().attempts()).isZero();
        assertThat(commands.sent).containsExactly(new Command.ConfirmSale(booking, PAYMENT));
    }

    /** Son tarihi geçen adımın komutu yeniden gider; geçmeyen ve biten saga'ya dokunulmaz. */
    @Test
    void overdueStepsAreResent() {
        service.start(booking);
        BookingSnapshot ended = booking("key-2");
        service.start(ended);
        service.reply(ended.bookingId(), new Reply.Declined("INSUFFICIENT_FUNDS"));
        BookingSnapshot recent = booking("key-3");
        clock.now = NOW.plusSeconds(20);
        service.start(recent);
        commands.sent.clear();
        clock.now = NOW.plus(TIMEOUT).plusSeconds(1);

        assertThat(service.resendOverdue()).isEqualTo(1);

        assertThat(commands.sent).containsExactly(new Command.Charge(booking));
        assertThat(saga().attempts()).isEqualTo(1);
        assertThat(saga().deadline()).isEqualTo(clock.now.plus(TIMEOUT.multipliedBy(2)));
        assertThat(counted(SagaMetrics.RESENT, SagaMetrics.STEP, "charging")).isEqualTo(1);
        assertThat(service.resendOverdue()).isZero();
    }

    /** Yeniden gönderimle aynı anda yanıt geldi: yeniden gönderim yazılmaz, sayılmaz. */
    @Test
    void aResendThatLosesTheRaceIsNotCounted() {
        service.start(booking);
        commands.sent.clear();
        clock.now = NOW.plus(TIMEOUT).plusSeconds(1);
        repository.beforeUpdate = () -> {
            Saga current = saga();
            repository.rows.put(
                    current.id(),
                    current.on(new Reply.Captured(PAYMENT), NOW, TIMEOUT)
                            .orElseThrow()
                            .saga());
        };

        assertThat(service.resendOverdue()).isZero();
        assertThat(commands.sent).isEmpty();
    }

    private long counted(String metric, AttributeKey<String> key, String value) {
        return reader.collectAllMetrics().stream()
                .filter(data -> data.getName().equals(metric))
                .map(MetricData::getLongSumData)
                .flatMap(sum -> sum.getPoints().stream())
                .filter(point -> point.getAttributes().equals(Attributes.of(key, value)))
                .mapToLong(LongPointData::getValue)
                .sum();
    }

    /** Bellekte depo: anahtar ve etkin rezervasyon tekil, güncelleme sürümle koşullu. */
    static class Repository implements SagaRepository {

        final Map<UUID, Saga> rows = new LinkedHashMap<>();
        final List<String> steps = new ArrayList<>();

        @Nullable
        Runnable beforeUpdate;

        @Override
        public boolean insert(Saga saga) {
            boolean taken = rows.values().stream()
                    .anyMatch(row ->
                            row.booking().requestKey().equals(saga.booking().requestKey())
                                    || (row.status().isActive()
                                            && row.booking()
                                                    .bookingId()
                                                    .equals(saga.booking().bookingId())));
            if (taken) {
                return false;
            }
            rows.put(saga.id(), saga);
            return true;
        }

        @Override
        public Optional<Saga> findActive(UUID bookingId) {
            return rows.values().stream()
                    .filter(saga -> saga.booking().bookingId().equals(bookingId)
                            && saga.status().isActive())
                    .findFirst();
        }

        @Override
        public boolean update(Saga next, int expectedVersion) {
            Runnable race = beforeUpdate;
            if (race != null) {
                beforeUpdate = null;
                race.run();
            }
            Saga stored = rows.get(next.id());
            if (stored == null || stored.version() != expectedVersion) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }

        @Override
        public List<Saga> findOverdue(Instant now, int limit) {
            return rows.values().stream()
                    .filter(saga -> saga.deadline() != null && saga.deadline().isBefore(now))
                    .sorted(Comparator.comparing(Saga::deadline))
                    .limit(limit)
                    .toList();
        }

        @Override
        public void recordStep(Saga saga, @Nullable SagaStatus from, String command, Instant at) {
            steps.add((from == null ? "-" : from.name()) + " " + saga.status() + " " + command);
        }
    }

    static class Commands implements SagaCommands {

        final List<Command> sent = new ArrayList<>();

        @Override
        public void send(Saga saga, Command command, Instant issuedAt) {
            sent.add(command);
        }
    }

    static class MovableClock extends Clock {

        Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
