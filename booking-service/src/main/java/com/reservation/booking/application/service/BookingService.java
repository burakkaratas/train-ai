package com.reservation.booking.application.service;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.booking.application.port.in.BookingQueries;
import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.application.port.out.InventoryHolds;
import com.reservation.booking.application.port.out.Payments;
import com.reservation.booking.application.port.out.Payments.Charge;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingPage;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Rezervasyon use case'leri (ADR-0046).
 *
 * <p><b>İşlem yok.</b> inventory beklenirken veritabanı bağlantısı tutulmaz (ADR-0033 ile aynı ders): yazma tek bir
 * {@code insert}, kendi işleminde. Aynı tutmanın iki isteği aynı anda gelirse ikisi de teklifi alır, tablodaki tekil
 * kısıt birini yazar; öbürü kazananı okur.
 */
@Service
class BookingService implements BookingCommands, BookingQueries {

    private final BookingRepository bookings;
    private final InventoryHolds inventory;
    private final Payments payments;
    private final Clock clock;

    BookingService(BookingRepository bookings, InventoryHolds inventory, Payments payments, Clock clock) {
        this.bookings = bookings;
        this.inventory = inventory;
        this.payments = payments;
        this.clock = clock;
    }

    @Override
    public Placement place(HoldRef hold, UUID customerId) {
        Optional<Booking> existing = bookings.findByHold(hold.holdId());
        if (existing.isPresent()) {
            return new Placement(sameRequest(existing.get(), hold, customerId), false);
        }
        HoldQuote quote = inventory.quote(hold, customerId);
        Instant now = clock.instant();
        Booking booking = Booking.open(BookingId.newId(now.toEpochMilli()), customerId, hold, quote, now);
        if (bookings.insert(booking)) {
            return new Placement(booking, true);
        }
        Booking winner = bookings.findByHold(hold.holdId()).orElseThrow(() -> Booking.holdNotFound(hold));
        return new Placement(sameRequest(winner, hold, customerId), false);
    }

    /**
     * Önce para, sonra satış (ADR-0047): müşteri ödeyemezse tutma satılmaz. Satış para alındıktan sonra reddedilirse
     * (tutma bu arada düştü, etkinlik iptal edildi) para hemen iade edilir; rezervasyon {@code FAILED}.
     *
     * <p><b>Yeniden deneme güvenli.</b> payment'a giden anahtar rezervasyondan ve müşterinin anahtarından türetilir
     * ({@link #paymentKey}): aynı istek yeniden denenince payment aynı ödemeyi döner, para ikinci kez alınmaz; inventory'nin
     * onayı da tekrarlanabilir (ADR-0042). İkisinin arasında bir hata (502) bırakırsa müşteri aynı anahtarla yeniden dener.
     */
    @Override
    public Booking pay(BookingId id, UUID customerId, String paymentMethod, String requestKey) {
        Booking booking = get(id, customerId);
        booking.requirePayable(clock.instant());
        Charge charge = payments.charge(booking, paymentMethod, paymentKey(id, requestKey));
        if (!charge.captured()) {
            throw new BusinessException(Reason.RULE_VIOLATION, "BKG-BUS-0005", id.value(), charge.declineReason());
        }
        Booking paid;
        try {
            inventory.confirm(booking.hold(), customerId);
            paid = booking.confirmed(charge.paymentId());
        } catch (BusinessException rejected) {
            // inventory satamaz: para tutulmaz. İade de tekrarlanabilir; ulaşılamazsa 502 ve yeniden deneme.
            payments.refund(charge.paymentId());
            paid = booking.failed(charge.paymentId());
        }
        if (bookings.update(paid)) {
            return paid;
        }
        // Aynı anda başka bir istek yazdı (yalnızca aynı ödemeyle olabilir: payment ikinci ödemeyi açmaz).
        return get(id, customerId);
    }

    /**
     * payment'a giden Idempotency-Key: rezervasyonun ve müşterinin anahtarının özeti (UUID v3). Müşterinin anahtarı
     * doğrudan gitseydi iki müşterinin aynı anahtarı payment'ta çakışırdı (payment anahtarı çağıran servisle saklar,
     * müşteriyle değil); uzunluğu da sabit kalır.
     */
    static String paymentKey(BookingId id, String requestKey) {
        return UUID.nameUUIDFromBytes((id.value() + ":" + requestKey).getBytes(StandardCharsets.UTF_8))
                .toString();
    }

    @Override
    public Booking get(BookingId id, UUID customerId) {
        return bookings.findById(id)
                .filter(booking -> booking.customerId().equals(customerId))
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "BKG-BUS-0003", id.value()));
    }

    @Override
    public BookingPage list(@Nullable BookingId after, int limit, UUID customerId) {
        List<Booking> found = bookings.listByCustomer(customerId, after, limit + 1);
        if (found.size() <= limit) {
            return new BookingPage(found, null);
        }
        List<Booking> page = found.subList(0, limit);
        return new BookingPage(page, page.getLast().id());
    }

    /** Tutmanın rezervasyonu başka bir müşterinin ya da başka bir adresin: varlığı sızmaz, tutma "yok". */
    private static Booking sameRequest(Booking booking, HoldRef hold, UUID customerId) {
        if (!booking.isTheSameRequest(customerId, hold)) {
            throw Booking.holdNotFound(hold);
        }
        return booking;
    }
}
