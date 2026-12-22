package com.reservation.booking.application.service;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.booking.application.port.in.BookingQueries;
import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.application.port.out.BookingEvents;
import com.reservation.booking.application.port.out.BookingExpiries;
import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.application.port.out.InventoryHolds;
import com.reservation.booking.application.port.out.Payments;
import com.reservation.booking.application.port.out.Payments.ActivePayment;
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
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Rezervasyon use case'leri (ADR-0046).
 *
 * <p><b>İşlem yalnızca yazma ve olay için.</b> inventory ve payment beklenirken veritabanı bağlantısı tutulmaz (ADR-0033
 * ile aynı ders). Rezervasyonun yazılması ile olayı outbox'a yazmak tek işlemdir (ADR-0075, {@link #written}): biri olup
 * öbürü olmaz. Aynı tutmanın iki isteği aynı anda gelirse ikisi de teklifi alır, tablodaki tekil kısıt birini yazar;
 * öbürü kazananı okur, olayı yalnızca kazanan yazar.
 *
 * <p><b>Ödeme, koreografiyle</b> (ADR-0074): müşterinin isteği {@code PAYING} yazar ve {@code PAYMENT_REQUESTED}
 * yayınlar; payment parayı alır, inventory satar, sonuç olaylarla gelir ({@link PaymentOutcomes}). booking kimseye
 * komut vermez, yalnızca kendi olayını yayınlar ve başkalarınınkini dinler.
 *
 * <p><b>Süre aşımı</b> (ADR-0044): rezervasyon açılırken kalıcı bir tetik kurulur (tutmanın bitişi ve
 * {@code booking.expiry.grace}); rezervasyon kapanınca kaldırılır. Tetik cluster'da bir kez çalışır ve {@link #expire}'ı
 * çağırır. Koreografinin emniyet ağı da odur: başka servisin olayı gelmezse (DLT'ye düştü, o servis işlemeden çöktü)
 * {@code PAYING} rezervasyonu payment'a ve inventory'ye HTTP ile sorarak kapatır.
 */
@Service
@EnableConfigurationProperties(BookingExpiryProperties.class)
class BookingService implements BookingCommands, BookingQueries, PaymentOutcomes {

    private static final Logger LOG = LoggerFactory.getLogger(BookingService.class);

    private final BookingRepository bookings;
    private final InventoryHolds inventory;
    private final Payments payments;
    private final BookingExpiries expiries;
    private final BookingExpiryProperties expiry;
    private final Clock clock;
    private final BookingMetrics metrics;
    private final BookingEvents events;
    private final TransactionOperations transactions;

    BookingService(
            BookingRepository bookings,
            InventoryHolds inventory,
            Payments payments,
            BookingExpiries expiries,
            BookingExpiryProperties expiry,
            Clock clock,
            BookingMetrics metrics,
            BookingEvents events,
            TransactionOperations transactions) {
        this.bookings = bookings;
        this.inventory = inventory;
        this.payments = payments;
        this.expiries = expiries;
        this.expiry = expiry;
        this.clock = clock;
        this.metrics = metrics;
        this.events = events;
        this.transactions = transactions;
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
        if (written(() -> bookings.insert(booking), () -> events.publish(booking, now))) {
            metrics.created(hold.kind());
            return new Placement(booking, true);
        }
        Booking winner = bookings.findByHold(hold.holdId()).orElseThrow(() -> Booking.holdNotFound(hold));
        return new Placement(sameRequest(winner, hold, customerId), false);
    }

    /**
     * Ödeme isteği (ADR-0074): rezervasyon {@code PAYING}, ardından {@code PAYMENT_REQUESTED}. Para burada alınmaz;
     * istek payment'a beklemeden gider, müşteri 202 alır ve sonucu sorgular.
     *
     * <p><b>Yeniden deneme güvenli.</b> payment'a giden anahtar rezervasyondan ve müşterinin anahtarından türetilir
     * ({@link #paymentKey}): aynı istek iki kez gelirse payment ikinci ödemeyi açmaz. Aynı anahtarla tekrarlanan HTTP
     * isteğini giriş adapter'ı (Idempotency-Key) ayırır; buraya gelmez.
     */
    @Override
    public Booking pay(BookingId id, UUID customerId, String paymentMethod, String requestKey) {
        Booking booking = get(id, customerId);
        Instant now = clock.instant();
        booking.requirePayable(now);
        Booking paying = booking.paying();
        if (!written(
                () -> bookings.update(paying, BookingStatus.PENDING_PAYMENT),
                () -> events.paymentRequested(paying, paymentMethod, paymentKey(id, requestKey), now))) {
            // Aynı anda başka bir anahtarla gelen istek kazandı: rezervasyon artık ödeme beklemiyor.
            Booking current = get(id, customerId);
            throw new BusinessException(Reason.CONFLICT, "BKG-BUS-0004", id.value(), current.statusAt(now));
        }
        return paying;
    }

    @Override
    public void paymentFailed(BookingId id, String reason) {
        // Rezervasyon yeniden ödeme bekler; tetik yerinde kalır (tutmanın bitişinde kapatır). Olay ve bildirim yok.
        settle(id, paying -> paying.paymentFailed(reason), false);
    }

    @Override
    public void sold(BookingId id, UUID paymentId) {
        settle(id, paying -> paying.confirmed(paymentId), true).ifPresent(confirmed -> {
            metrics.confirmed(confirmed.hold().kind());
            closed(confirmed);
        });
    }

    @Override
    public void refunded(BookingId id, UUID paymentId) {
        settle(id, paying -> paying.failed(paymentId), true).ifPresent(failed -> {
            metrics.failed(failed.hold().kind());
            closed(failed);
        });
    }

    /**
     * Sonucu bekleyen rezervasyona olayın sonucunu yazar. Tekrarlanabilir: rezervasyon {@code PAYING} değilse (olay ikinci
     * kez geldi, süre aşımı işi kapattı, rezervasyon bu serviste yok) ya da aynı anda başkası yazdıysa boş döner.
     * {@code announced} ise yeni durumun olayı aynı işlemde yazılır.
     */
    private Optional<Booking> settle(BookingId id, UnaryOperator<Booking> outcome, boolean announced) {
        Optional<Booking> paying = bookings.findById(id).filter(found -> found.status() == BookingStatus.PAYING);
        if (paying.isEmpty()) {
            LOG.atInfo()
                    .addKeyValue("event.action", "booking.payment.outcome")
                    .addKeyValue("booking.id", id.value())
                    .log("Payment outcome skipped, booking is not awaiting one");
            return Optional.empty();
        }
        Booking next = outcome.apply(paying.get());
        boolean written = written(() -> bookings.update(next, BookingStatus.PAYING), () -> {
            if (announced) {
                events.publish(next, clock.instant());
            }
        });
        return written ? Optional.of(next) : Optional.empty();
    }

    /**
     * Kapanan rezervasyonun tetiği kaldırılır. Kalsa da zararsız (kapanmış rezervasyona dokunmaz); kaldırmak boşa
     * çalışmasını önler.
     */
    private void closed(Booking booking) {
        expiries.cancel(booking.id());
    }

    /**
     * Yazma ve olayı tek işlemde (ADR-0075): yazma tutarsa olay outbox'a yazılır, ikisi birlikte commit edilir. Yazma
     * tutmazsa (yarışı kaybetti) olay yazılmaz; olay yazılamazsa yazma da geri alınır.
     *
     * @return yazma tuttu mu
     */
    private boolean written(BooleanSupplier write, Runnable announce) {
        return Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!write.getAsBoolean()) {
                return false;
            }
            announce.run();
            return true;
        }));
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
     * Süre aşımı: tetik tutmanın bitişinden {@code grace} sonra çalışır. Ödeme isteği bitişten önce kabul edilir
     * ({@link Booking#requirePayable}); sonucu bu arada olaylarla gelir.
     *
     * <p>Kapanmış rezervasyona dokunulmaz; tetik erken çalıştıysa (düğümlerin saati) zamanına yeniden kurulur. Sonuç
     * gelmediyse (ödeme bekleyen ya da {@code PAYING}) koreografinin emniyet ağı çalışır (ADR-0074): etkin ödeme yoksa
     * para alınmamıştır, {@code EXPIRED}. Para alınmış ama sonucu gelmemişse (bir olay kayboldu ya da DLT'ye düştü)
     * satış HTTP ile yapılır: inventory satış onayını tekrarlanabilir yapar; tutma bu arada satılmışsa aynı satışı
     * alır, düşmüşse para iade edilir. Ödeme sürüyorsa (payment'ın takılı ödeme işi kapatacak) ya da bir servise
     * ulaşılamazsa tetik {@code retry} sonraya kurulur.
     */
    @Override
    public void expire(BookingId id) {
        Optional<Booking> found = bookings.findById(id).filter(Booking::isOpen);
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
            written(() -> bookings.update(closed, booking.status()), () -> events.publish(closed, clock.instant()));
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
