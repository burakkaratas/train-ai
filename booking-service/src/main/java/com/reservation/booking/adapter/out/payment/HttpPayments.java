package com.reservation.booking.adapter.out.payment;

import com.reservation.booking.application.port.out.Payments;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.error.ReservationException;
import com.reservation.platform.error.SystemException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * {@link Payments} portunun gerçekleştirimi: payment'ın ödeme uç noktaları (ADR-0047).
 *
 * <p><b>Hata çevirisi</b> (ADR-0041): rezervasyonun başka bir ödemesi sürüyor ya da alınmış (409) ve ödeme
 * sağlayıcısına ulaşılamıyor (502) booking'in koduna çevrilir. Gerisi 502 kalır.
 */
@Component
@ImportHttpServices(group = "payment", types = PaymentClient.class)
class HttpPayments implements Payments {

    /** Rezervasyonun etkin bir ödemesi var; ya da aynı anahtarla ilk istek sürüyor. */
    private static final Set<String> IN_PROGRESS =
            Set.of("PAY-BUS-0001", PlatformErrorCodes.IDEMPOTENT_REQUEST_IN_PROGRESS);

    /** payment'ın etkin durumları: sürüyor ya da para alındı. */
    private static final Set<String> ACTIVE = Set.of("PENDING", "CAPTURED");

    /** Ödeme sağlayıcısına ulaşılamadı; para alınmadı. */
    private static final String PROVIDER_UNREACHABLE = "PAY-API-0001";

    private final PaymentClient client;

    HttpPayments(PaymentClient client) {
        this.client = client;
    }

    @Override
    public Charge charge(Booking booking, String paymentMethod, String idempotencyKey) {
        PaymentClient.Payment payment;
        try {
            payment = client.create(
                    idempotencyKey,
                    new PaymentClient.NewPayment(
                            booking.id().value(),
                            booking.customerId(),
                            booking.providerId(),
                            new PaymentClient.Amount(
                                    booking.price().amount(),
                                    booking.price().currency().getCurrencyCode()),
                            paymentMethod));
        } catch (ApiCallException failed) {
            throw translate(failed, booking);
        }
        return switch (payment.status()) {
            case "CAPTURED" -> new Charge(payment.id(), null);
            case "DECLINED" -> {
                String reason = payment.declineReason();
                yield new Charge(payment.id(), reason == null ? "DECLINED" : reason);
            }
            // Yeni ödeme ya alınır ya reddedilir; başka bir durum (ör. tekrarda REFUNDED) bu akışta beklenmez.
            default -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
    }

    @Override
    public void refund(UUID paymentId) {
        try {
            client.refund(paymentId);
        } catch (ApiCallException failed) {
            throw translate(failed, null);
        }
    }

    /** Etkin ödeme: payment'ın kısmi tekil indeksi en çok birine izin verir. */
    @Override
    public Optional<ActivePayment> active(BookingId booking) {
        return client.list(booking.value()).items().stream()
                .filter(payment -> ACTIVE.contains(payment.status()))
                .findFirst()
                .map(payment -> new ActivePayment(payment.id(), payment.status().equals("CAPTURED")));
    }

    @Override
    public void assignProvider(BookingId booking, UUID providerId) {
        client.assignProvider(new PaymentClient.ProviderAssignment(booking.value(), providerId));
    }

    private static ReservationException translate(ApiCallException failed, @Nullable Booking booking) {
        RemoteError remote = failed.remote();
        @Nullable String code = remote == null ? null : remote.errorCode();
        if (remote == null || code == null) {
            return failed;
        }
        if (booking != null && remote.status() == 409 && IN_PROGRESS.contains(code)) {
            return new BusinessException(
                    Reason.CONFLICT, "BKG-BUS-0007", booking.id().value());
        }
        // İadede para alınmıştır: "para alınmadı" demek yanlış olur; iade hatası 502 kalır, yeniden deneme yine
        // güvenli.
        if (booking != null && remote.status() == 502 && PROVIDER_UNREACHABLE.equals(code)) {
            return new ApiCallException("BKG-API-0001", failed);
        }
        return failed;
    }
}
