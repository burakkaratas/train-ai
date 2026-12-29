package com.reservation.payment.application.service;

import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.application.port.in.PaymentQueries;
import com.reservation.payment.application.port.in.PaymentRequests;
import com.reservation.payment.application.port.out.PaymentEvents;
import com.reservation.payment.application.port.out.PaymentProvider;
import com.reservation.payment.application.port.out.PaymentProvider.Captured;
import com.reservation.payment.application.port.out.PaymentProvider.Charge;
import com.reservation.payment.application.port.out.PaymentProvider.Declined;
import com.reservation.payment.application.port.out.PaymentRepository;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.payment.domain.PaymentSubject;
import com.reservation.payment.domain.StatusTotal;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Ödeme use case'leri (ADR-0047).
 *
 * <p><b>Önce kayıt, sonra sağlayıcı.</b> Ödeme sağlayıcıya gitmeden {@code PENDING} yazılır, yanıtla güncellenir.
 * Sağlayıcı parayı alıp yanıt kaybolsa bile elde bir kayıt ve sağlayıcıya verilmiş bir anahtar (ödeme kimliği) kalır.
 * Tersi (önce sağlayıcı) parası alınmış ama kaydı olmayan ödeme bırakabilirdi.
 *
 * <p><b>İşlem yalnızca yazma ve olay için.</b> Sağlayıcı beklenirken veritabanı bağlantısı tutulmaz (ADR-0033 ile aynı
 * ders). Sonucun yazılması ile olayı outbox'a yazmak tek işlemdir (ADR-0075, {@link #written}).
 *
 * <p><b>Takılı ödeme.</b> Servis {@code PENDING} yazıp sağlayıcının yanıtını yazamadan durursa (çökme, dağıtım) ödeme
 * {@code PENDING} kalır ve rezervasyonun yeni ödemesini engeller (kısmi tekil indeks). {@link #settleStalePayments}
 * {@code payment.pending.stale-after} (varsayılan bir dakika) kadar eskiyen {@code PENDING} ödemenin sonucunu
 * sağlayıcıya sorar (ADR-0044, Quartz işi). Süre, bir isteğin sağlayıcıyı beklediği en uzun süreden çok uzun olmalı:
 * sürmekte olan bir ödeme "takılı" sayılmasın.
 *
 * <p><b>Sonuç olayı</b> (ADR-0074): ödeme sonuçlanınca (alındı, reddedildi, sağlayıcıya ulaşılamadı, iade edildi)
 * konusunun topic'ine yazılır (ADR-0104); ödemenin HTTP ile mi komutla mı açıldığına bakılmaz.
 */
@Service
class PaymentService implements PaymentCommands, PaymentQueries, PaymentRequests {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentService.class);

    /** Bir turda en çok kaç takılı ödeme kapatılır; kalanı sonraki turda. */
    static final int BATCH = 100;

    private final PaymentRepository payments;
    private final PaymentProvider provider;
    private final Clock clock;
    private final Duration staleAfter;
    private final PaymentMetrics metrics;
    private final PaymentEvents events;
    private final TransactionOperations transactions;

    PaymentService(
            PaymentRepository payments,
            PaymentProvider provider,
            Clock clock,
            @Value("${payment.pending.stale-after:1m}") Duration staleAfter,
            PaymentMetrics metrics,
            PaymentEvents events,
            TransactionOperations transactions) {
        this.payments = payments;
        this.provider = provider;
        this.clock = clock;
        this.staleAfter = staleAfter;
        this.metrics = metrics;
        this.events = events;
        this.transactions = transactions;
    }

    @Override
    public Payment pay(UUID bookingId, UUID customerId, UUID providerId, Money amount, String method) {
        Payment pending = Payment.pending(
                PaymentId.newId(clock.millis()),
                new PaymentSubject.Booking(bookingId),
                customerId,
                providerId,
                amount,
                method,
                null,
                clock.instant());
        if (!payments.insert(pending)) {
            throw new BusinessException(Reason.CONFLICT, "PAY-BUS-0001", bookingId);
        }
        return charge(pending);
    }

    @Override
    public void request(
            PaymentSubject subject, UUID customerId, UUID providerId, Money amount, String method, String requestKey) {
        Optional<Payment> earlier = payments.findByRequestKey(requestKey);
        if (earlier.isPresent()) {
            repeated(earlier.get());
            return;
        }
        Payment pending = Payment.pending(
                PaymentId.newId(clock.millis()),
                subject,
                customerId,
                providerId,
                amount,
                method,
                requestKey,
                clock.instant());
        if (!payments.insert(pending)) {
            // Aynı istek aynı anda iki kez (anahtar) ya da konunun başka bir anahtarla etkin ödemesi var.
            payments.findByRequestKey(requestKey)
                    .ifPresentOrElse(
                            this::repeated,
                            () -> about(LOG.atWarn(), subject)
                                    .log("Payment request skipped, its subject has another active payment"));
            return;
        }
        try {
            charge(pending);
        } catch (ApiCallException unreachable) {
            // Para alınmadı; FAILED yazıldı ve yayınlandı: isteyen müşteriye yeniden ödeme açar.
            about(LOG.atInfo(), subject)
                    .addKeyValue("error.code", unreachable.code())
                    .log("Payment request failed, provider unreachable");
        }
    }

    private static LoggingEventBuilder about(LoggingEventBuilder log, PaymentSubject subject) {
        LoggingEventBuilder request = log.addKeyValue("event.action", "payment.request");
        return switch (subject) {
            case PaymentSubject.Booking(UUID bookingId) -> request.addKeyValue("booking.id", bookingId);
            case PaymentSubject.MembershipPeriod(UUID membershipId, int period) ->
                request.addKeyValue("membership.id", membershipId).addKeyValue("membership.period", period);
        };
    }

    /** Tekrar gelen istek: sonuçlanmışsa sonucu yeniden yayınlanır (ilk yayın kaybolmuş olabilir); sürüyorsa beklenir. */
    private void repeated(Payment payment) {
        if (payment.status() != PaymentStatus.PENDING) {
            announce(payment);
        }
    }

    /**
     * Sağlayıcıya gider, sonucu yazar ve yayınlar. Sağlayıcıya ulaşılamazsa {@code FAILED} yazılır ve yayınlanır, hata
     * çağırana döner. Bu arada takılı ödeme işi ödemeyi kapattıysa (koşullu güncelleme) sonucu o yayınlamıştır.
     */
    private Payment charge(Payment pending) {
        Charge charge;
        try {
            charge = provider.charge(pending.id(), pending.amount(), pending.method());
        } catch (RuntimeException unreachable) {
            // Para alınmadı: ödeme etkin değil, konusu yeni bir ödemeyle yeniden denenebilir.
            settle(failed(pending, clock.instant()), PaymentStatus.PENDING);
            throw unreachable;
        }
        Payment done = settled(pending, charge, clock.instant());
        settle(done, PaymentStatus.PENDING);
        return done;
    }

    /** Ödemeyi {@code next} durumuna geçirir ve sonucunu yayınlar; durumu artık {@code expected} değilse {@code false}. */
    private boolean settle(Payment next, PaymentStatus expected) {
        return written(() -> payments.update(next, expected), () -> events.publish(next, next.updatedAt()));
    }

    /**
     * Yazma ve olayı tek işlemde (ADR-0075): yazma tutarsa olay outbox'a yazılır, ikisi birlikte commit edilir. Yazma
     * tutmazsa (koşullu güncellemeyi başkası kazandı) olay yazılmaz; olay yazılamazsa yazma da geri alınır.
     *
     * @return yazma tuttu mu
     */
    private boolean written(BooleanSupplier write, Runnable announce) {
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!write.getAsBoolean()) {
                return false;
            }
            announce.run();
            return true;
        }));
    }

    /**
     * Yazması olmayan olay (tekrar gelen istek, sağlayıcıdan sonraki iade): kendi işleminde. Anı durumun değiştiği an
     * ({@code updatedAt}), yayın anı değil (ADR-0082): aynı durum değişikliğinin yeniden yayını aynı sürüm ve aynı anla
     * gider, okuma modeli onu bir kez sayar.
     */
    private void announce(Payment payment) {
        transactions.executeWithoutResult(_ -> events.publish(payment, payment.updatedAt()));
    }

    /**
     * Durum önce {@code REFUNDED} yapılır, sonra sağlayıcıya gidilir: aynı anda gelen iki iadeden yalnızca biri
     * sağlayıcıya gider. Sağlayıcıya ulaşılamazsa durum geri alınır.
     */
    @Override
    public Payment refund(PaymentId id) {
        Payment payment = get(id);
        if (payment.status() == PaymentStatus.REFUNDED) {
            // Tekrar gelen iade (HTTP ya da satılamadı olayı): sonuç yeniden yayınlanır; iade sağlayıcıdan sonra, olayı
            // yazılmadan durmuş olabilir.
            announce(payment);
            return payment;
        }
        Payment refunded = payment.refunded(clock.instant());
        if (!payments.update(refunded, PaymentStatus.CAPTURED)) {
            // Başka bir istek araya girdi: onun sonucuna göre karar verilir.
            return refund(id);
        }
        try {
            provider.refund(Objects.requireNonNull(payment.providerReference()), payment.amount());
        } catch (RuntimeException unreachable) {
            payments.update(refunded.refundUndone(clock.instant()), PaymentStatus.REFUNDED);
            throw unreachable;
        }
        metrics.refunded();
        announce(refunded);
        return refunded;
    }

    @Override
    public int settleStalePayments() {
        int closed = 0;
        for (Payment pending : payments.findPendingCreatedBefore(clock.instant().minus(staleAfter), BATCH)) {
            Optional<Charge> charge = provider.lookup(pending.id());
            Instant now = clock.instant();
            Payment done = charge.map(seen -> settled(pending, seen, now)).orElseGet(() -> failed(pending, now));
            // Bu arada ödemeyi isteğin kendisi kapattıysa (koşullu güncelleme) ona dokunulmaz.
            if (settle(done, PaymentStatus.PENDING)) {
                closed++;
            }
        }
        return closed;
    }

    private Payment settled(Payment pending, Charge charge, Instant now) {
        return switch (charge) {
            case Captured captured -> {
                metrics.captured();
                yield pending.captured(captured.reference(), now);
            }
            case Declined declined -> {
                metrics.declined(declined.reason());
                yield pending.declined(declined.reason(), now);
            }
        };
    }

    /** Sağlayıcıya ulaşılamadı ya da takılı ödeme orada yok: para alınmadı. */
    private Payment failed(Payment pending, Instant now) {
        metrics.failed();
        return pending.failed(now);
    }

    @Override
    public Payment get(PaymentId id) {
        return payments.findById(id)
                .filter(payment -> payment.subject() instanceof PaymentSubject.Booking)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "PAY-BUS-0002", id.value()));
    }

    @Override
    public List<Payment> listByBooking(UUID bookingId) {
        return payments.findByBooking(bookingId);
    }

    @Override
    public List<StatusTotal> dailyTotals(LocalDate day) {
        return payments.totalsSettledBetween(
                day.atStartOfDay(ZoneOffset.UTC).toInstant(),
                day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
    }
}
