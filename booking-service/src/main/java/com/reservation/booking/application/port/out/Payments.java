package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Çıkış portu: payment-service'teki ödemeler (ADR-0047). */
public interface Payments {

    /**
     * Rezervasyonun parasını alır. Aynı {@code idempotencyKey} ile tekrarlanan çağrı parayı yeniden almaz, aynı ödemeyi
     * alır: payment'a ulaşılamayıp yeniden denenen çağrı güvenlidir. Rezervasyonun başka bir anahtarla sürmekte olan ya
     * da alınmış ödemesi varsa 409 ({@code BKG-BUS-0007}); sağlayıcıya ulaşılamazsa 502 ({@code BKG-API-0001}).
     */
    Charge charge(Booking booking, String paymentMethod, String idempotencyKey);

    /** Alınmış parayı geri verir; tekrarlanabilir. */
    void refund(UUID paymentId);

    /**
     * Rezervasyonun etkin ödemesi (ADR-0044): sürmekte olan ya da parası alınmış; yoksa boş. Süre aşımı işi, parası
     * alınmış ama rezervasyona yazılamamış ödemeyi böyle bulur.
     */
    Optional<ActivePayment> active(BookingId booking);

    /**
     * Rezervasyonun sağlayıcısı yazılmamış ödemelerine sağlayıcıyı yazar (ADR-0057, eski satırların doldurulması).
     * Tekrarlanabilir: yazılmış sağlayıcıya dokunulmaz; ödemesi olmayan rezervasyon için bir şey yapmaz.
     */
    void assignProvider(BookingId booking, UUID providerId);

    /**
     * Etkin ödeme.
     *
     * @param captured para alındı; {@code false}: ödeme sürüyor, sonucu henüz bilinmiyor
     */
    record ActivePayment(UUID paymentId, boolean captured) {}

    /**
     * Ödemenin sonucu.
     *
     * @param declineReason reddedildiyse sağlayıcının nedeni; para alındıysa yok
     */
    record Charge(UUID paymentId, @Nullable String declineReason) {

        public boolean captured() {
            return declineReason == null;
        }
    }
}
