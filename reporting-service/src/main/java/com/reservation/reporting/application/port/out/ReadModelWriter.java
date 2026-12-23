package com.reservation.reporting.application.port.out;

import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.ChangeSource;
import com.reservation.reporting.domain.PaymentChange;
import java.time.Instant;
import java.util.List;

/**
 * Okuma modelinin yazarı (ADR-0082): her çağrı tablo başına bir toplu yazma. Yalnızca ekler; son durumu ve tekrarı
 * tablonun motoru çözer (ReplacingMergeTree).
 */
public interface ReadModelWriter {

    /** Rezervasyonların son durumu ve huninin satırları. */
    void bookings(List<BookingChange> changes);

    /** Ödemelerin sonuçları. */
    void payments(List<PaymentChange> changes);

    /** Kaynağın su seviyesi: okuma modeline yazılmış en yeni olayın anı. */
    void advance(ChangeSource source, Instant latest);
}
