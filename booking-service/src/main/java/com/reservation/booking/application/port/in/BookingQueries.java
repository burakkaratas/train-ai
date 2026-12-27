package com.reservation.booking.application.port.in;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingPage;
import com.reservation.booking.domain.StatusTotal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Giriş portu: müşterinin kendi rezervasyonları. Başkasının rezervasyonu "yok" (ADR-0014). */
public interface BookingQueries {

    /** Rezervasyon yoksa ya da başkasınınsa 404 ({@code BKG-BUS-0003}). */
    Booking get(BookingId id, UUID customerId);

    /**
     * Müşterinin rezervasyonları, eskiden yeniye ya da ({@code newestFirst}, ADR-0099) yeniden eskiye; verilen sırada
     * {@code after}'dan sonrakiler.
     */
    BookingPage list(@Nullable BookingId after, int limit, boolean newestFirst, UUID customerId);

    /**
     * Günün (UTC) açılan rezervasyonları, durum ve para birimi başına sayı ve tutar toplamı (ADR-0087): okuma modelinin
     * mutabakatı için, yalnızca servis hesabı.
     */
    List<StatusTotal> dailyTotals(LocalDate day);
}
