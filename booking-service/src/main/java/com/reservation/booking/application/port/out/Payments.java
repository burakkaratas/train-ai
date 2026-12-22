package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.BookingId;
import java.util.Optional;
import java.util.UUID;

/**
 * Çıkış portu: payment-service'teki ödemeler, HTTP ile (ADR-0047). step-09'dan beri parayı payment olayla alır
 * (ADR-0074); burada yalnızca süre aşımı işinin emniyet ağı kalır: etkin ödemeyi bulmak ve satılamayanı iade etmek.
 */
public interface Payments {

    /** Alınmış parayı geri verir; tekrarlanabilir. */
    void refund(UUID paymentId);

    /**
     * Rezervasyonun etkin ödemesi (ADR-0044): sürmekte olan ya da parası alınmış; yoksa boş. Süre aşımı işi, parası
     * alınmış ama rezervasyona yazılamamış ödemeyi böyle bulur.
     */
    Optional<ActivePayment> active(BookingId booking);

    /**
     * Etkin ödeme.
     *
     * @param captured para alındı; {@code false}: ödeme sürüyor, sonucu henüz bilinmiyor
     */
    record ActivePayment(UUID paymentId, boolean captured) {}
}
