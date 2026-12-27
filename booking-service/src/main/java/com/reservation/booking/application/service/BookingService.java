package com.reservation.booking.application.service;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.booking.application.port.in.BookingQueries;
import com.reservation.booking.application.port.in.CancellationOutcomes;
import com.reservation.booking.application.port.in.PaymentOutcomes;
import com.reservation.booking.application.port.in.ProviderCancellations;
import com.reservation.booking.application.port.out.BookingEvents;
import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.application.port.out.InventoryHolds;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingPage;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.CancellationReason;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.StatusTotal;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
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
 * <p><b>Ödeme, orkestrasyonla</b> (ADR-0076): müşterinin isteği {@code PAYING} yazar ve {@code PAYMENT_REQUESTED}
 * yayınlar; saga-service ödemenin sagasını başlatır (payment parayı alır, inventory satar, satamazsa para iade edilir),
 * sonucu booking'e komutla söyler ({@link PaymentOutcomes}). booking ne payment'ı ne inventory'nin satışını çağırır.
 *
 * <p><b>İptal de öyle</b> (ADR-0094): müşterinin isteği ya da sağlayıcının katalog olayı ({@link ProviderCancellations})
 * onaylı rezervasyonu {@code CANCELLING} yazar ve {@code CANCEL_REQUESTED} yayınlar; saga inventory'ye satışı geri
 * aldırır, payment'a iade ettirir, sonucu komutla söyler ({@link CancellationOutcomes}). İade kuralı inventory'de:
 * başlamış etkinliği müşteri geri alamaz, rezervasyon onaya döner.
 *
 * <p><b>Süre aşımı</b> (ADR-0044, #65): tekrarlayan bir tarama işi cluster'da tek kopyada {@link #expireDue}'yu
 * çağırır; tutmasının bitişinden {@code booking.expiry.grace} geçmiş, ödeme bekleyen rezervasyonlar kapanır.
 * Rezervasyon başına tetik yok: tetik kurmak ve silmek Quartz'ın küme kilidini ({@code QRTZ_LOCKS}) alıyordu, yük
 * altında bütün yazmalar o satırda sıraya giriyordu. {@code PAYING} rezervasyon saga'nındır: tarama ona dokunmaz.
 */
@Service
@EnableConfigurationProperties(BookingExpiryProperties.class)
class BookingService
        implements BookingCommands, BookingQueries, PaymentOutcomes, CancellationOutcomes, ProviderCancellations {

    private static final Logger LOG = LoggerFactory.getLogger(BookingService.class);

    /** Sağlayıcının iptalinde bir sayfada iptale giren rezervasyon sayısı; sayfa dolu geldikçe bir sonrakine geçilir. */
    static final int CANCELLATION_BATCH = 200;

    private final BookingRepository bookings;
    private final InventoryHolds inventory;
    private final BookingExpiryProperties expiry;
    private final Clock clock;
    private final BookingMetrics metrics;
    private final BookingEvents events;
    private final TransactionOperations transactions;

    BookingService(
            BookingRepository bookings,
            InventoryHolds inventory,
            BookingExpiryProperties expiry,
            Clock clock,
            BookingMetrics metrics,
            BookingEvents events,
            TransactionOperations transactions) {
        this.bookings = bookings;
        this.inventory = inventory;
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

    /**
     * Müşterinin iptali (ADR-0094): rezervasyon {@code CANCELLING}, ardından {@code CANCEL_REQUESTED}; saga gerisini
     * yapar. {@code expected} ({@code If-Match}) istemcinin gördüğü sürüm: tutmazsa 412. Aynı anahtarla tekrarlanan
     * HTTP isteğini giriş adapter'ı ayırır; olayın sürümü saga'nın anahtarı olur, aynı geçişin olayı iki kez gelse de
     * tek saga açılır.
     */
    @Override
    public Booking cancel(BookingId id, UUID customerId, ExpectedVersion expected) {
        Booking booking = get(id, customerId);
        expected.check(booking.version());
        booking.requireCancellable();
        Booking cancelling = booking.cancelling(CancellationReason.CUSTOMER);
        Instant now = clock.instant();
        if (!written(
                () -> bookings.update(cancelling, BookingStatus.CONFIRMED), () -> events.publish(cancelling, now))) {
            // Aynı anda başka bir istek (ya da sağlayıcının iptali) kazandı.
            Booking current = get(id, customerId);
            throw new BusinessException(Reason.CONFLICT, "BKG-BUS-0008", id.value(), current.status());
        }
        return cancelling;
    }

    @Override
    public void paymentFailed(BookingId id, String reason) {
        // Rezervasyon yeniden ödeme bekler; tetik yerinde kalır (tutmanın bitişinde kapatır). Olay ve bildirim yok.
        settle(id, BookingStatus.PAYING, paying -> paying.paymentFailed(reason), null);
    }

    @Override
    public void sold(BookingId id, UUID paymentId) {
        settle(id, BookingStatus.PAYING, paying -> paying.confirmed(paymentId), events::publish)
                .ifPresent(confirmed -> metrics.confirmed(confirmed.hold().kind()));
    }

    @Override
    public void refunded(BookingId id, UUID paymentId) {
        settle(id, BookingStatus.PAYING, paying -> paying.failed(paymentId), events::publish)
                .ifPresent(failed -> metrics.failed(failed.hold().kind()));
    }

    @Override
    public void cancelled(BookingId id, UUID paymentId) {
        settle(id, BookingStatus.CANCELLING, cancelling -> cancelling.cancelled(), events::publish)
                .ifPresent(cancelled -> metrics.cancelled(cancelled.hold().kind()));
    }

    @Override
    public void kept(BookingId id, String reason) {
        settle(
                id,
                BookingStatus.CANCELLING,
                Booking::kept,
                (kept, now) -> events.cancellationRejected(kept, reason, now));
    }

    /**
     * Sonucu bekleyen rezervasyona olayın sonucunu yazar. Tekrarlanabilir: rezervasyon {@code awaiting} durumunda değilse
     * (komut ikinci kez geldi, rezervasyon bu arada başka yere gitti, bu serviste yok) ya da aynı anda başkası yazdıysa
     * boş döner. {@code announcement} varsa yeni durumun olayı aynı işlemde yazılır.
     */
    private Optional<Booking> settle(
            BookingId id,
            BookingStatus awaiting,
            UnaryOperator<Booking> outcome,
            @Nullable BiConsumer<Booking, Instant> announcement) {
        Optional<Booking> found = bookings.findById(id).filter(booking -> booking.status() == awaiting);
        if (found.isEmpty()) {
            LOG.atInfo()
                    .addKeyValue("event.action", "booking.outcome")
                    .addKeyValue("booking.id", id.value())
                    .addKeyValue("booking.awaiting", awaiting.name())
                    .log("Outcome skipped, booking is not awaiting one");
            return Optional.empty();
        }
        Booking next = outcome.apply(found.get());
        boolean written = written(() -> bookings.update(next, awaiting), () -> {
            if (announcement != null) {
                announcement.accept(next, clock.instant());
            }
        });
        return written ? Optional.of(next) : Optional.empty();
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

    /**
     * Süre aşımı taraması: tutmasının bitişinden {@code grace} geçmiş, ödeme bekleyen rezervasyonlar {@code batch}'lik
     * sayfalarla kapanır. Sayfa dolu geldikçe bir sonrakine geçilir; bir sayfada hiçbiri kapanmadıysa (hepsini aynı
     * anda başka bir istek yazdı) tur biter, kalanı sonraki tur görür.
     */
    @Override
    public int expireDue() {
        return inPages(
                expiry.batch(),
                limit -> bookings.findDue(clock.instant().minus(expiry.grace()), limit),
                this::expireOne);
    }

    @Override
    public int eventCancelled(UUID eventId) {
        return inPages(
                CANCELLATION_BATCH,
                limit -> bookings.findConfirmedByEvent(eventId, limit),
                id -> cancelOne(id, CancellationReason.EVENT_CANCELLED));
    }

    @Override
    public int resourceClosed(UUID resourceId) {
        return inPages(
                CANCELLATION_BATCH,
                limit -> bookings.findConfirmedByResource(resourceId, limit),
                id -> cancelOne(id, CancellationReason.RESOURCE_CLOSED));
    }

    /**
     * Sayfa sayfa geçiş: {@code page} sayfayı okur, {@code change} her rezervasyonu değiştirir (değişen sorgunun dışına
     * çıkar). Sayfa dolu geldikçe bir sonrakine geçilir; bir sayfada hiçbiri değişmediyse tur biter.
     *
     * @return değişen rezervasyon sayısı
     */
    private static int inPages(
            int batch, Function<Integer, List<BookingId>> page, Function<BookingId, Boolean> change) {
        int changed = 0;
        List<BookingId> ids;
        int changedInPage;
        do {
            ids = page.apply(batch);
            changedInPage = 0;
            for (BookingId id : ids) {
                if (change.apply(id)) {
                    changedInPage++;
                }
            }
            changed += changedInPage;
        } while (ids.size() == batch && changedInPage > 0);
        return changed;
    }

    /**
     * Tek rezervasyonun süre aşımı: tekrarlanabilir. Kapanmış rezervasyona, süresi dolmamışa (düğümlerin saati) ve
     * {@code PAYING}'e (sonucu saga yazar, ADR-0076; saga parayı alamazsa rezervasyon yeniden ödeme bekler, sonraki tur
     * onu kapatır) dokunulmaz.
     */
    private boolean expireOne(BookingId id) {
        Optional<Booking> found = bookings.findById(id).filter(Booking::isOpen);
        if (found.isEmpty()) {
            return false;
        }
        Booking booking = found.get();
        if (clock.instant().isBefore(dueAt(booking)) || booking.status() == BookingStatus.PAYING) {
            return false;
        }
        Booking expired = booking.expired();
        if (written(() -> bookings.update(expired, booking.status()), () -> events.publish(expired, clock.instant()))) {
            metrics.expired(booking.hold().kind());
            return true;
        }
        return false;
    }

    /** Sağlayıcının iptalinde tek rezervasyon: onaylıysa iptale girer; değilse (bu arada müşteri iptal etti) atlanır. */
    private boolean cancelOne(BookingId id, CancellationReason reason) {
        Optional<Booking> found = bookings.findById(id).filter(booking -> booking.status() == BookingStatus.CONFIRMED);
        if (found.isEmpty()) {
            return false;
        }
        Booking cancelling = found.get().cancelling(reason);
        return written(
                () -> bookings.update(cancelling, BookingStatus.CONFIRMED),
                () -> events.publish(cancelling, clock.instant()));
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
    public BookingPage list(@Nullable BookingId after, int limit, boolean newestFirst, UUID customerId) {
        List<Booking> found = bookings.listByCustomer(customerId, after, limit + 1, newestFirst);
        if (found.size() <= limit) {
            return new BookingPage(found, null);
        }
        List<Booking> page = found.subList(0, limit);
        return new BookingPage(page, page.getLast().id());
    }

    @Override
    public List<StatusTotal> dailyTotals(LocalDate day) {
        Instant from = day.atStartOfDay(ZoneOffset.UTC).toInstant();
        return bookings.totalsOpenedBetween(
                from, day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
    }

    /** Tutmanın rezervasyonu başka bir müşterinin ya da başka bir adresin: varlığı sızmaz, tutma "yok". */
    private static Booking sameRequest(Booking booking, HoldRef hold, UUID customerId) {
        if (!booking.isTheSameRequest(customerId, hold)) {
            throw Booking.holdNotFound(hold);
        }
        return booking;
    }
}
