package com.reservation.payment.application.service;

import com.reservation.payment.application.port.in.PaymentCommands;
import com.reservation.payment.application.port.in.PaymentQueries;
import com.reservation.payment.application.port.out.PaymentProvider;
import com.reservation.payment.application.port.out.PaymentProvider.Captured;
import com.reservation.payment.application.port.out.PaymentProvider.Charge;
import com.reservation.payment.application.port.out.PaymentProvider.Declined;
import com.reservation.payment.application.port.out.PaymentRepository;
import com.reservation.payment.domain.Money;
import com.reservation.payment.domain.Payment;
import com.reservation.payment.domain.PaymentId;
import com.reservation.payment.domain.PaymentStatus;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Ödeme use case'leri (ADR-0047).
 *
 * <p><b>Önce kayıt, sonra sağlayıcı.</b> Ödeme sağlayıcıya gitmeden {@code PENDING} yazılır, yanıtla güncellenir.
 * Sağlayıcı parayı alıp yanıt kaybolsa bile elde bir kayıt ve sağlayıcıya verilmiş bir anahtar (ödeme kimliği) kalır.
 * Tersi (önce sağlayıcı) parası alınmış ama kaydı olmayan ödeme bırakabilirdi.
 *
 * <p><b>İşlem yok.</b> Sağlayıcı beklenirken veritabanı bağlantısı tutulmaz (ADR-0033 ile aynı ders); her yazma kendi
 * işleminde.
 *
 * <p><b>Takılı ödeme.</b> Servis {@code PENDING} yazıp sağlayıcının yanıtını yazamadan durursa (çökme, dağıtım) ödeme
 * {@code PENDING} kalır ve rezervasyonun yeni ödemesini engeller (kısmi tekil indeks). {@link #settleStalePayments}
 * {@code payment.pending.stale-after} (varsayılan bir dakika) kadar eskiyen {@code PENDING} ödemenin sonucunu
 * sağlayıcıya sorar (ADR-0044, Quartz işi). Süre, bir isteğin sağlayıcıyı beklediği en uzun süreden çok uzun olmalı:
 * sürmekte olan bir ödeme "takılı" sayılmasın.
 */
@Service
class PaymentService implements PaymentCommands, PaymentQueries {

    /** Bir turda en çok kaç takılı ödeme kapatılır; kalanı sonraki turda. */
    static final int BATCH = 100;

    private final PaymentRepository payments;
    private final PaymentProvider provider;
    private final Clock clock;
    private final Duration staleAfter;
    private final PaymentMetrics metrics;

    PaymentService(
            PaymentRepository payments,
            PaymentProvider provider,
            Clock clock,
            @Value("${payment.pending.stale-after:1m}") Duration staleAfter,
            PaymentMetrics metrics) {
        this.payments = payments;
        this.provider = provider;
        this.clock = clock;
        this.staleAfter = staleAfter;
        this.metrics = metrics;
    }

    @Override
    public Payment pay(UUID bookingId, UUID customerId, @Nullable UUID providerId, Money amount, String method) {
        Payment pending = Payment.pending(
                PaymentId.newId(clock.millis()), bookingId, customerId, providerId, amount, method, clock.instant());
        if (!payments.insert(pending)) {
            throw new BusinessException(Reason.CONFLICT, "PAY-BUS-0001", bookingId);
        }
        Charge charge;
        try {
            charge = provider.charge(pending.id(), amount, method);
        } catch (RuntimeException unreachable) {
            // Para alınmadı: ödeme etkin değil, rezervasyon yeni bir ödemeyle yeniden denenebilir.
            payments.update(failed(pending, clock.instant()), PaymentStatus.PENDING);
            throw unreachable;
        }
        Payment done = settled(pending, charge, clock.instant());
        payments.update(done, PaymentStatus.PENDING);
        return done;
    }

    /**
     * Durum önce {@code REFUNDED} yapılır, sonra sağlayıcıya gidilir: aynı anda gelen iki iadeden yalnızca biri
     * sağlayıcıya gider. Sağlayıcıya ulaşılamazsa durum geri alınır.
     */
    @Override
    public Payment refund(PaymentId id) {
        Payment payment = get(id);
        if (payment.status() == PaymentStatus.REFUNDED) {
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
            payments.update(payment, PaymentStatus.REFUNDED);
            throw unreachable;
        }
        metrics.refunded();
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
            if (payments.update(done, PaymentStatus.PENDING)) {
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
    public int assignProvider(UUID bookingId, UUID providerId) {
        return payments.assignProvider(bookingId, providerId);
    }

    @Override
    public Payment get(PaymentId id) {
        return payments.findById(id)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "PAY-BUS-0002", id.value()));
    }

    @Override
    public List<Payment> listByBooking(UUID bookingId) {
        return payments.findByBooking(bookingId);
    }
}
