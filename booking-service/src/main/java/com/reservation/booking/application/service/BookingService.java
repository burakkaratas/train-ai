package com.reservation.booking.application.service;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.booking.application.port.in.BookingQueries;
import com.reservation.booking.application.port.out.BookingEvents;
import com.reservation.booking.application.port.out.BookingExpiries;
import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.application.port.out.InventoryHolds;
import com.reservation.booking.application.port.out.Payments;
import com.reservation.booking.application.port.out.Payments.ActivePayment;
import com.reservation.booking.application.port.out.Payments.Charge;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingPage;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * Rezervasyon use case'leri (ADR-0046).
 *
 * <p><b>İşlem yok.</b> inventory beklenirken veritabanı bağlantısı tutulmaz (ADR-0033 ile aynı ders): yazma tek bir
 * {@code insert}, kendi işleminde. Aynı tutmanın iki isteği aynı anda gelirse ikisi de teklifi alır, tablodaki tekil
 * kısıt birini yazar; öbürü kazananı okur.
 *
 * <p><b>Süre aşımı</b> (ADR-0044): rezervasyon açılırken kalıcı bir tetik kurulur (tutmanın bitişi ve
 * {@code booking.expiry.grace}); ödeme gelirse kaldırılır. Tetik cluster'da bir kez çalışır ve {@link #expire}'ı
 * çağırır.
 */
@Service
@EnableConfigurationProperties(BookingExpiryProperties.class)
class BookingService implements BookingCommands, BookingQueries {

    private static final Logger LOG = LoggerFactory.getLogger(BookingService.class);

    private final BookingRepository bookings;
    private final InventoryHolds inventory;
    private final Payments payments;
    private final BookingExpiries expiries;
    private final BookingExpiryProperties expiry;
    private final Clock clock;
    private final BookingMetrics metrics;
    private final BookingEvents events;

    BookingService(
            BookingRepository bookings,
            InventoryHolds inventory,
            Payments payments,
            BookingExpiries expiries,
            BookingExpiryProperties expiry,
            Clock clock,
            BookingMetrics metrics,
            BookingEvents events) {
        this.bookings = bookings;
        this.inventory = inventory;
        this.payments = payments;
        this.expiries = expiries;
        this.expiry = expiry;
        this.clock = clock;
        this.metrics = metrics;
        this.events = events;
    }

    @Override
    public Placement place(HoldRef hold, UUID customerId, Contact contact) {
        Optional<Booking> existing = bookings.findByHold(hold.holdId());
        if (existing.isPresent()) {
            return new Placement(sameRequest(existing.get(), hold, customerId), false);
        }
        HoldQuote quote = inventory.quote(hold, customerId);
        Instant now = clock.instant();
        Booking booking = Booking.open(BookingId.newId(now.toEpochMilli()), customerId, contact, hold, quote, now);
        // Önce tetik, sonra kayıt: kayıt yazılamazsa (yarışı kaybetti, veritabanı hatası) tetik boşa çalışır ve
        // rezervasyonu bulamaz. Tersi tetiği olmayan, hiç kapanmayan bir rezervasyon bırakabilirdi.
        expiries.schedule(booking.id(), dueAt(booking));
        if (bookings.insert(booking)) {
            metrics.created(hold.kind());
            events.publish(booking, now);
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
        Booking paid = sell(booking, charge.paymentId());
        if (bookings.update(paid)) {
            events.publish(paid, clock.instant());
            // Tetik kalsa da zararsız (kapanmış rezervasyona dokunmaz); kaldırmak boşa çalışmasını önler.
            expiries.cancel(id);
            return paid;
        }
        // Aynı anda başka bir istek yazdı (yalnızca aynı ödemeyle olabilir: payment ikinci ödemeyi açmaz).
        return get(id, customerId);
    }

    /** Satış: inventory satarsa CONFIRMED; satamazsa para tutulmaz, iade edilir, FAILED. */
    private Booking sell(Booking booking, UUID paymentId) {
        try {
            inventory.confirm(booking.hold(), booking.customerId());
            metrics.confirmed(booking.hold().kind());
            return booking.confirmed(paymentId);
        } catch (BusinessException rejected) {
            // İade de tekrarlanabilir; ulaşılamazsa 502 ve yeniden deneme.
            payments.refund(paymentId);
            metrics.failed(booking.hold().kind());
            return booking.failed(paymentId);
        }
    }

    /**
     * Süre aşımı: tetik tutmanın bitişinden {@code grace} sonra çalışır. Ödeme bitişten önce kabul edilir
     * ({@link Booking#requirePayable}); son anda başlayan ödeme isteği bu arada biter.
     *
     * <p>Kapanmış rezervasyona dokunulmaz; tetik erken çalıştıysa (düğümlerin saati) zamanına yeniden kurulur. Etkin
     * ödeme yoksa para alınmamıştır: {@code EXPIRED}. Para alınmış ama rezervasyona yazılamamışsa (ödeme isteği
     * satıştan önce yarıda kaldı) ödemenin kalanı yapılır: inventory satış onayını tekrarlanabilir yapar; tutma bu
     * arada satılmışsa aynı satışı alır, düşmüşse para iade edilir. Ödeme sürüyorsa (payment'ın takılı ödeme işi
     * kapatacak) ya da bir servise ulaşılamazsa tetik {@code retry} sonraya kurulur.
     */
    @Override
    public void expire(BookingId id) {
        Optional<Booking> found = bookings.findById(id).filter(b -> b.status() == BookingStatus.PENDING_PAYMENT);
        if (found.isEmpty()) {
            return;
        }
        Booking booking = found.get();
        Instant now = clock.instant();
        Instant due = dueAt(booking);
        if (now.isBefore(due)) {
            expiries.schedule(id, due);
            return;
        }
        try {
            Optional<ActivePayment> payment = payments.active(id);
            if (payment.isPresent() && !payment.get().captured()) {
                LOG.atInfo()
                        .addKeyValue("booking.id", id.value())
                        .addKeyValue("booking.expiry.retry", expiry.retry())
                        .log("Booking expiry postponed, payment still pending");
                expiries.schedule(id, now.plus(expiry.retry()));
                return;
            }
            Booking closed = payment.map(paid -> sell(booking, paid.paymentId()))
                    .orElseGet(() -> {
                        metrics.expired(booking.hold().kind());
                        return booking.expired();
                    });
            if (bookings.update(closed)) {
                events.publish(closed, clock.instant());
            }
        } catch (ApiCallException unreachable) {
            LOG.warn(
                    "Rezervasyon {}: süre aşımı yapılamadı ({}), {} sonra yeniden",
                    id.value(),
                    unreachable.code(),
                    expiry.retry());
            expiries.schedule(id, now.plus(expiry.retry()));
        }
    }

    private Instant dueAt(Booking booking) {
        return booking.expiresAt().plus(expiry.grace());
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
