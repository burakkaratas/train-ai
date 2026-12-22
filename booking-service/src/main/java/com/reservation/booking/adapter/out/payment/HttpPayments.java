package com.reservation.booking.adapter.out.payment;

import com.reservation.booking.application.port.out.Payments;
import com.reservation.booking.domain.BookingId;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * {@link Payments} portunun gerçekleştirimi: payment'ın ödeme uç noktaları (ADR-0047).
 *
 * <p>step-09'dan beri parayı payment olayla alır (ADR-0074): burada yalnızca süre aşımı işinin emniyet ağı kalır
 * (etkin ödemeyi bulmak, satılamayanı iade etmek).
 */
@Component
@ImportHttpServices(group = "payment", types = PaymentClient.class)
class HttpPayments implements Payments {

    /** payment'ın etkin durumları: sürüyor ya da para alındı. */
    private static final Set<String> ACTIVE = Set.of("PENDING", "CAPTURED");

    private final PaymentClient client;

    HttpPayments(PaymentClient client) {
        this.client = client;
    }

    /**
     * Hata çevrilmez: payment'ın "sağlayıcıya ulaşılamadı, para alınmadı" kodu iadede yanlış olurdu (para alınmıştır);
     * 502 olduğu gibi kalır, süre aşımı işi yeniden dener.
     */
    @Override
    public void refund(UUID paymentId) {
        client.refund(paymentId);
    }

    /** Etkin ödeme: payment'ın kısmi tekil indeksi en çok birine izin verir. */
    @Override
    public Optional<ActivePayment> active(BookingId booking) {
        return client.list(booking.value()).items().stream()
                .filter(payment -> ACTIVE.contains(payment.status()))
                .findFirst()
                .map(payment -> new ActivePayment(payment.id(), payment.status().equals("CAPTURED")));
    }
}
