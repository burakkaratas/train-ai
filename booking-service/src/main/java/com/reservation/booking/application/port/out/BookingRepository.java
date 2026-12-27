package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.StatusTotal;
import java.time.Instant;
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

    /**
     * Süresi dolmuş, ödeme bekleyen ({@code PENDING_PAYMENT}) rezervasyonlar: tutmanın bitişi {@code expiredBefore}'dan
     * önce ya da ona eşit; bitişi en eski olan önce, en çok {@code limit} tane (#65). {@code PAYING} dışarıda: sonucu
     * saga yazar (ADR-0076).
     */
    List<BookingId> findDue(Instant expiredBefore, int limit);

    /**
     * Etkinliğin onaylı ({@code CONFIRMED}) rezervasyonları (slot ve adet), kimlik sırasıyla, en çok {@code limit} tane
     * (ADR-0094): sağlayıcı etkinliği iptal edince hepsi iptale girer. Kısmi indeksten (V12).
     */
    List<BookingId> findConfirmedByEvent(UUID eventId, int limit);

    /** Kaynağın onaylı rezervasyonları (aralık): sağlayıcı kaynağı kapatınca hepsi iptale girer. Kısmi indeksten (V12). */
    List<BookingId> findConfirmedByResource(UUID resourceId, int limit);

    /** Müşterinin rezervasyonları, kimlik sırasıyla, {@code after}'dan sonra; en çok {@code limit} tane. */
    List<Booking> listByCustomer(UUID customerId, @Nullable BookingId after, int limit, boolean newestFirst);

    /**
     * {@code [from, to)} aralığında açılan rezervasyonların durum ve para birimi başına sayısı ve tutar toplamı
     * (ADR-0087). Aralık kimlikten (UUIDv7'nin zamanı): okuma modeli açılış anını kimlikten çıkarır, iki taraf aynı
     * sınırı görür; sorgu yalnızca aralığın partition'larını okur.
     */
    List<StatusTotal> totalsOpenedBetween(Instant from, Instant to);
}
