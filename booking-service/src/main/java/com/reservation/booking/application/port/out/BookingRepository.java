package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Çıkış portu: rezervasyonların deposu. */
public interface BookingRepository {

    /**
     * Rezervasyonu yazar. Aynı tutmanın rezervasyonu zaten varsa (aynı anda gelen iki istek) yazmaz, {@code false}
     * döner; kazanan rezervasyon {@link #findByHold} ile okunur.
     */
    boolean insert(Booking booking);

    /**
     * Rezervasyonun yeni durumunu yazar: durumu, ödemesi, ret nedeni ve sürümü. Rezervasyon hâlâ {@code expected}
     * durumunda ve bir önceki sürümdeyse ({@code next.version() - 1}, ADR-0082) yazılır; değilse (aynı anda başka bir
     * istek yazdı, olay ikinci kez geldi, durum arada gidip aynı yere döndü) yazmaz, {@code false} döner.
     */
    boolean update(Booking next, BookingStatus expected);

    Optional<Booking> findById(BookingId id);

    Optional<Booking> findByHold(UUID holdId);

    /** Müşterinin rezervasyonları, kimlik sırasıyla, {@code after}'dan sonra; en çok {@code limit} tane. */
    List<Booking> listByCustomer(UUID customerId, @Nullable BookingId after, int limit);
}
