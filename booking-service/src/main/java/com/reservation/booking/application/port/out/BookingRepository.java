package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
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
     * Ödenen rezervasyonu yazar: durumu ve ödemesi. Rezervasyon hâlâ ödeme bekliyorsa yazılır; beklemiyorsa (aynı anda
     * başka bir istek yazdı) yazmaz, {@code false} döner.
     */
    boolean update(Booking paid);

    Optional<Booking> findById(BookingId id);

    Optional<Booking> findByHold(UUID holdId);

    /** Müşterinin rezervasyonları, kimlik sırasıyla, {@code after}'dan sonra; en çok {@code limit} tane. */
    List<Booking> listByCustomer(UUID customerId, @Nullable BookingId after, int limit);

    /**
     * Sağlayıcısı yazılmamış ve kapanmış ({@code PENDING_PAYMENT} olmayan) rezervasyonlar, kimlik sırasıyla,
     * {@code after}'dan sonra; en çok {@code limit} tane (ADR-0057). Ödeme bekleyen rezervasyon beklenir: yeni bir
     * ödemesi açılabilir, o ödeme de sağlayıcıyı bekler.
     */
    List<Booking> findWithoutProvider(@Nullable BookingId after, int limit);

    /** Rezervasyonun sağlayıcısını yazar; yazılmışsa dokunmaz, {@code false} döner. */
    boolean assignProvider(BookingId id, UUID providerId);
}
