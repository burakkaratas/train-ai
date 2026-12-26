package com.reservation.saga.application.service;

import com.reservation.platform.logging.EventOutcome;
import com.reservation.platform.logging.LogEvents;
import com.reservation.saga.application.port.in.Sagas;
import com.reservation.saga.application.port.out.SagaCommands;
import com.reservation.saga.application.port.out.SagaRepository;
import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Reply;
import com.reservation.saga.domain.Saga;
import com.reservation.saga.domain.SagaStatus;
import com.reservation.saga.domain.Transition;
import com.reservation.saga.domain.UuidV7;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Ödeme ve iptal saga'larının orkestratörü (ADR-0076, ADR-0094).
 *
 * <p>Her adım tek işlem: saga'nın satırı koşullu yazılır (sürüm), geçiş günlüğe düşer, komut outbox'a yazılır
 * (ADR-0075). Satırı yazamayan (başka bir pod aynı yanıtı işledi) komutu da yazmaz. Yanıt tekrar gelirse saga artık
 * başka adımdadır, {@link Saga#on} boş döner.
 */
@Service
@EnableConfigurationProperties(SagaProperties.class)
public class SagaService implements Sagas {

    static final int BATCH = 100;

    private static final Logger LOG = LoggerFactory.getLogger(SagaService.class);

    private final SagaRepository sagas;
    private final SagaCommands commands;
    private final TransactionOperations transactions;
    private final SagaMetrics metrics;
    private final SagaProperties properties;
    private final Clock clock;

    SagaService(
            SagaRepository sagas,
            SagaCommands commands,
            TransactionOperations transactions,
            SagaMetrics metrics,
            SagaProperties properties,
            Clock clock) {
        this.sagas = sagas;
        this.commands = commands;
        this.transactions = transactions;
        this.metrics = metrics;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void start(BookingSnapshot booking) {
        Instant now = clock.instant();
        Transition start = Saga.start(UuidV7.generate(now.toEpochMilli()), booking, now, properties.stepTimeout());
        if (started(start, now)) {
            metrics.started();
        } else {
            LOG.atDebug()
                    .addKeyValue("booking.id", booking.bookingId())
                    .log("Payment request already has a saga, skipped");
        }
    }

    @Override
    public void startCancellation(BookingSnapshot booking, UUID paymentId, String reason) {
        Instant now = clock.instant();
        Transition start = Saga.startCancellation(
                UuidV7.generate(now.toEpochMilli()), booking, paymentId, reason, now, properties.stepTimeout());
        if (started(start, now)) {
            metrics.cancellationStarted();
        } else {
            // Aynı istek ikinci kez geldi ya da rezervasyonun ödeme saga'sı henüz bitmedi (booking onaylı olmadan
            // iptale
            // izin vermez; yine de olursa yanıt tekrar gelince yeniden denenmez: booking CANCELLING'de kalır, zaman
            // aşımı
            // yok). Saga'nın günlüğünde görünür.
            LOG.atWarn()
                    .addKeyValue("booking.id", booking.bookingId())
                    .addKeyValue("saga.request_key", booking.requestKey())
                    .log("Cancellation request already has a saga or the booking has an active one, skipped");
        }
    }

    /** Yeni saga'yı ve ilk komutunu tek işlemde yazar; anahtar ya da etkin saga çakışırsa yazmaz. */
    private boolean started(Transition start, Instant now) {
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!sagas.insert(start.saga())) {
                return false;
            }
            write(start, null, now);
            return true;
        }));
    }

    @Override
    public void reply(UUID bookingId, Reply reply) {
        Instant now = clock.instant();
        Optional<Saga> active = sagas.findActive(bookingId);
        Optional<Transition> transition = active.flatMap(saga -> saga.on(reply, now, properties.stepTimeout()));
        if (transition.isEmpty()) {
            LOG.atDebug()
                    .addKeyValue("booking.id", bookingId)
                    .addKeyValue("saga.reply", reply.getClass().getSimpleName())
                    .log("Reply not expected by an active saga, skipped");
            return;
        }
        Saga current = active.orElseThrow();
        if (advance(current, transition.get(), now)) {
            metrics.reached(transition.get().saga().status());
        } else {
            // Aynı yanıtı başka bir pod işledi ya da araya zaman aşımı girdi: güncel haline göre yeniden karar verilir.
            reply(bookingId, reply);
        }
    }

    @Override
    public int resendOverdue() {
        Instant now = clock.instant();
        int resent = 0;
        for (Saga overdue : sagas.findOverdue(now, BATCH)) {
            Optional<Transition> retry = overdue.retried(now, properties.stepTimeout());
            if (retry.isPresent() && advance(overdue, retry.get(), now)) {
                metrics.commandResent(overdue.status());
                LogEvents.event(LOG.atWarn(), "saga.resend", EventOutcome.SUCCESS)
                        .addKeyValue("saga.id", overdue.id())
                        .addKeyValue("booking.id", overdue.booking().bookingId())
                        .addKeyValue("saga.step", overdue.status().name())
                        .addKeyValue("saga.attempts", retry.get().saga().attempts())
                        .log("Saga step overdue, command resent");
                resent++;
            }
        }
        return resent;
    }

    private boolean advance(Saga current, Transition transition, Instant now) {
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!sagas.update(transition.saga(), current.version())) {
                return false;
            }
            write(transition, current.status(), now);
            return true;
        }));
    }

    private void write(Transition transition, @Nullable SagaStatus from, Instant now) {
        sagas.recordStep(
                transition.saga(), from, transition.command().getClass().getSimpleName(), now);
        commands.send(transition.saga(), transition.command(), now);
    }
}
