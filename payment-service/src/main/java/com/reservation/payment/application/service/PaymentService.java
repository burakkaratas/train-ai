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
import java.util.Objects;
import java.util.UUID;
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
 */
@Service
class PaymentService implements PaymentCommands, PaymentQueries {

    private final PaymentRepository payments;
    private final PaymentProvider provider;
    private final Clock clock;

    PaymentService(PaymentRepository payments, PaymentProvider provider, Clock clock) {
        this.payments = payments;
        this.provider = provider;
        this.clock = clock;
    }

    @Override
    public Payment pay(UUID bookingId, UUID customerId, Money amount, String method) {
        Payment pending = Payment.pending(
                PaymentId.newId(clock.millis()), bookingId, customerId, amount, method, clock.instant());
        if (!payments.insert(pending)) {
            throw new BusinessException(Reason.CONFLICT, "PAY-BUS-0001", bookingId);
        }
        Charge charge;
        try {
            charge = provider.charge(pending.id(), amount, method);
        } catch (RuntimeException unreachable) {
            // Para alınmadı: ödeme etkin değil, rezervasyon yeni bir ödemeyle yeniden denenebilir.
            payments.update(pending.failed(clock.instant()), PaymentStatus.PENDING);
            throw unreachable;
        }
        Payment done = switch (charge) {
            case Captured captured -> pending.captured(captured.reference(), clock.instant());
            case Declined declined -> pending.declined(declined.reason(), clock.instant());
        };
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
        return refunded;
    }

    @Override
    public Payment get(PaymentId id) {
        return payments.findById(id)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "PAY-BUS-0002", id.value()));
    }
}
