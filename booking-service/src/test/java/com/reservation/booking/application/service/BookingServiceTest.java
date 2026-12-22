package com.reservation.booking.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.application.port.in.BookingCommands.Placement;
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
import com.reservation.booking.domain.Money;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.PlatformErrorCodes;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class BookingServiceTest {

    static final Instant NOW = Instant.parse("2026-12-18T10:00:00Z");
    static final UUID AYSE = UUID.randomUUID();
    static final UUID JOHN = UUID.randomUUID();
    /** Satan sağlayıcı (ADR-0057): sahte inventory'nin her teklifinde. */
    static final UUID ORHAN = UUID.randomUUID();

    static final Money PRICE = Money.of(new BigDecimal("750.00"), "TRY");
    /** Rezervasyonu açanın e-postası ve dili (token'dan, ADR-0072). */
    static final Contact CONTACT = new Contact("ayse@reservation.test", "tr");

    final Bookings bookings = new Bookings();
    final Inventory inventory = new Inventory();
    static final BookingExpiryProperties EXPIRY =
            new BookingExpiryProperties(Duration.ofMinutes(1), Duration.ofMinutes(2));

    final FakePayments payments = new FakePayments();
    final Transactions transactions = new Transactions();
    final Events events = new Events(transactions);
    final Expiries expiries = new Expiries();
    final MovableClock clock = new MovableClock();
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();
    final BookingService service = new BookingService(
            bookings,
            inventory,
            payments,
            expiries,
            EXPIRY,
            clock,
            new BookingMetrics(openTelemetry),
            events,
            transactions);

    @Test
    void aHoldIsBookedAtItsQuote() {
        HoldRef hold = inventory.held(AYSE);

        Placement placement = service.place(hold, AYSE, CONTACT);

        assertThat(placement.created()).isTrue();
        assertThat(placement.booking().price()).isEqualTo(PRICE);
        assertThat(placement.booking().expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
        assertThat(placement.booking().providerId()).isEqualTo(ORHAN);
        assertThat(bookings.findByHold(hold.holdId())).contains(placement.booking());
        assertThat(inventory.asked).containsExactly(AYSE);
    }

    /** Olay (ADR-0072): açılan rezervasyon bir kez yayınlanır, açılış anıyla ve alıcısıyla; tekrarlanan istek yayınlamaz. */
    @Test
    void anOpenedBookingIsPublishedOnce() {
        HoldRef hold = inventory.held(AYSE);
        Booking booking = service.place(hold, AYSE, CONTACT).booking();

        service.place(hold, AYSE, CONTACT);

        assertThat(events.published).containsExactly(Map.entry(booking, NOW));
        assertThat(booking.contact()).isEqualTo(CONTACT);
    }

    /** Yarışı kaybeden istek kazananı döner ama yayınlamaz: kazanan kendi olayını yayınladı. */
    @Test
    void theLoserOfARaceDoesNotPublish() {
        HoldRef hold = inventory.held(AYSE);
        bookings.racing = Booking.open(
                BookingId.newId(NOW.toEpochMilli()), AYSE, CONTACT, hold, inventory.quote(hold, AYSE), NOW);

        service.place(hold, AYSE, CONTACT);

        assertThat(events.published).isEmpty();
    }

    @Test
    void aRepeatedRequestReturnsTheBookingWithoutAskingInventory() {
        HoldRef hold = inventory.held(AYSE);
        Booking first = service.place(hold, AYSE, CONTACT).booking();

        Placement again = service.place(hold, AYSE, CONTACT);

        assertThat(again).isEqualTo(new Placement(first, false));
        assertThat(inventory.asked).hasSize(1);
    }

    @Test
    void anotherCustomersOrAnotherAddressesBookingIsNotFound() {
        HoldRef hold = inventory.held(AYSE);
        service.place(hold, AYSE, CONTACT);

        notFound(() -> service.place(hold, JOHN, CONTACT), "BKG-BUS-0001");
        notFound(
                () -> service.place(new HoldRef.Slot(UUID.randomUUID(), hold.holdId()), AYSE, CONTACT), "BKG-BUS-0001");
        assertThat(inventory.asked).hasSize(1);
    }

    /** Aynı anda gelen öbür istek önce yazdı: kazanan döner, yeni satır yok. */
    @Test
    void theConcurrentWinnerIsReturned() {
        HoldRef hold = inventory.held(AYSE);
        Booking winner = Booking.open(
                BookingId.newId(NOW.toEpochMilli()), AYSE, CONTACT, hold, inventory.quote(hold, AYSE), NOW);
        bookings.racing = winner;

        assertThat(service.place(hold, AYSE, CONTACT)).isEqualTo(new Placement(winner, false));
        assertThat(bookings.rows).containsOnlyKeys(winner.id());
    }

    @Test
    void theConcurrentWinnerOfAnotherCustomerIsNotFound() {
        HoldRef hold = inventory.held(AYSE);
        bookings.racing = Booking.open(
                BookingId.newId(NOW.toEpochMilli()),
                JOHN,
                Contact.NONE,
                hold,
                new HoldQuote(hold.holdId(), JOHN, ORHAN, PRICE, NOW.plus(Duration.ofMinutes(10))),
                NOW);

        notFound(() -> service.place(hold, AYSE, CONTACT), "BKG-BUS-0001");
    }

    @Test
    void aCustomerGetsOnlyTheirOwnBooking() {
        Booking booking = service.place(inventory.held(AYSE), AYSE, CONTACT).booking();

        assertThat(service.get(booking.id(), AYSE)).isEqualTo(booking);
        notFound(() -> service.get(booking.id(), JOHN), "BKG-BUS-0003");
        notFound(() -> service.get(BookingId.newId(NOW.toEpochMilli()), AYSE), "BKG-BUS-0003");
    }

    @Test
    void theListIsPagedWithACursor() {
        List<Booking> placed = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            placed.add(service.place(inventory.held(AYSE), AYSE, CONTACT).booking());
        }
        placed.sort(Comparator.comparing(booking -> booking.id().value()));
        service.place(inventory.held(JOHN), JOHN, CONTACT);

        BookingPage first = service.list(null, 2, AYSE);
        assertThat(first.items()).containsExactlyElementsOf(placed.subList(0, 2));
        assertThat(first.next()).isEqualTo(placed.get(1).id());
        BookingPage last = service.list(first.next(), 2, AYSE);
        assertThat(last.items()).containsExactly(placed.get(2));
        assertThat(last.next()).isNull();
        assertThat(service.list(null, 3, AYSE).next()).isNull();
    }

    @Nested
    class Pay {

        final Booking booking =
                service.place(inventory.held(AYSE), AYSE, CONTACT).booking();

        Booking pay(String key) {
            return service.pay(booking.id(), AYSE, "card", key);
        }

        /** Koreografi (ADR-0074): para burada alınmaz; PAYING yazılır, istek olayla gider. */
        @Test
        void payingWritesTheRequestAndPublishesIt() {
            Booking paying = pay("k1");

            assertThat(paying.status()).isEqualTo(BookingStatus.PAYING);
            assertThat(paying.paymentId()).isNull();
            assertThat(bookings.findById(booking.id())).contains(paying);
            assertThat(events.requests)
                    .containsExactly(new Requested(paying, "card", BookingService.paymentKey(booking.id(), "k1"), NOW));
            // Rezervasyonun kendi durum olayı yok: istek olayı onun yerine.
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
            assertThat(inventory.sold).isEmpty();
            assertThat(payments.refunded).isEmpty();
            assertThat(expiries.cancelled).isEmpty();
        }

        /** payment'a giden anahtar: aynı istek aynı anahtar, başka rezervasyon ya da istek başka anahtar. */
        @Test
        void thePaymentKeyIsDerivedFromTheBookingAndTheRequest() {
            pay("k1");

            assertThat(events.requests)
                    .extracting(Requested::key)
                    .containsExactly(BookingService.paymentKey(booking.id(), "k1"));
            assertThat(BookingService.paymentKey(booking.id(), "k1"))
                    .isEqualTo(BookingService.paymentKey(booking.id(), "k1"))
                    .isNotEqualTo(BookingService.paymentKey(booking.id(), "k2"))
                    .isNotEqualTo(BookingService.paymentKey(BookingId.newId(NOW.toEpochMilli()), "k1"))
                    .hasSize(36);
        }

        /** Sonucu beklenen rezervasyon ikinci kez ödenmez; başka anahtarla da. */
        @Test
        void aPayingBookingIsNotPaidAgain() {
            pay("k1");

            assertThatThrownBy(() -> pay("k2")).isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo("BKG-BUS-0004");
                assertThat(e.reason()).isEqualTo(BusinessException.Reason.CONFLICT);
                assertThat(e.args()).containsExactly(booking.id().value(), BookingStatus.PAYING);
            });
            assertThat(events.requests).hasSize(1);
        }

        /** Reddedilen ödemeden sonra yeniden ödenir; önceki ret nedeni silinir. */
        @Test
        void aDeclinedBookingIsPaidAgain() {
            pay("k1");
            service.paymentFailed(booking.id(), "INSUFFICIENT_FUNDS");

            Booking again = pay("k2");

            assertThat(again.status()).isEqualTo(BookingStatus.PAYING);
            assertThat(again.paymentFailure()).isNull();
            assertThat(events.requests)
                    .extracting(Requested::key)
                    .containsExactly(
                            BookingService.paymentKey(booking.id(), "k1"),
                            BookingService.paymentKey(booking.id(), "k2"));
        }

        @Test
        void anExpiredHoldIsNotPaid() {
            clock.now = booking.expiresAt();

            assertThatThrownBy(() -> pay("k1"))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.args())
                                    .containsExactly(booking.id().value(), BookingStatus.EXPIRED));
            assertThat(events.requests).isEmpty();
        }

        @Test
        void onlyTheCustomerPays() {
            notFound(() -> service.pay(booking.id(), JOHN, "card", "k1"), "BKG-BUS-0003");
            assertThat(events.requests).isEmpty();
        }

        /** Okuma ile yazma arasında başka bir istek PAYING yazdı: 409 ve yazılan durum; olay yayınlanmaz. */
        @Test
        void theConcurrentWriterWins() {
            bookings.beforeUpdate = () -> bookings.rows.put(booking.id(), booking.paying());

            assertThatThrownBy(() -> pay("k1")).isInstanceOfSatisfying(BusinessException.class, e -> {
                assertThat(e.code()).isEqualTo("BKG-BUS-0004");
                assertThat(e.args()).containsExactly(booking.id().value(), BookingStatus.PAYING);
            });
            assertThat(events.requests).isEmpty();
        }
    }

    /** Ödemenin sonucu, payment'ın ve inventory'nin olaylarından (ADR-0074). */
    @Nested
    class Outcome {

        final Booking booking =
                service.place(inventory.held(AYSE), AYSE, CONTACT).booking();
        final Booking paying = service.pay(booking.id(), AYSE, "card", "k1");
        final UUID payment = UUID.randomUUID();

        Booking stored() {
            return bookings.findById(booking.id()).orElseThrow();
        }

        @Test
        void aSoldHoldConfirmsTheBooking() {
            clock.now = NOW.plusSeconds(5);

            service.sold(booking.id(), payment);

            assertThat(stored().status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(stored().paymentId()).isEqualTo(payment);
            assertThat(events.published.getLast()).isEqualTo(Map.entry(stored(), NOW.plusSeconds(5)));
            assertThat(expiries.cancelled).containsExactly(booking.id());
        }

        /** inventory satamadı, payment iade etti: FAILED. */
        @Test
        void aRefundedPaymentFailsTheBooking() {
            service.refunded(booking.id(), payment);

            assertThat(stored().status()).isEqualTo(BookingStatus.FAILED);
            assertThat(stored().paymentId()).isEqualTo(payment);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.FAILED);
            assertThat(expiries.cancelled).containsExactly(booking.id());
        }

        /** Ret: rezervasyon yeniden ödeme bekler, nedeni yazılır; tetik yerinde, olay yok. */
        @Test
        void aDeclinedPaymentReopensTheBooking() {
            service.paymentFailed(booking.id(), "INSUFFICIENT_FUNDS");

            assertThat(stored().status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
            assertThat(stored().paymentFailure()).isEqualTo("INSUFFICIENT_FUNDS");
            assertThat(stored().paymentId()).isNull();
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
            assertThat(expiries.cancelled).isEmpty();
        }

        /** Olay en az bir kez gelir: ikincisi kapanmış rezervasyona dokunmaz, ikinci kez yayınlamaz. */
        @Test
        void aRepeatedOutcomeIsIgnored() {
            service.sold(booking.id(), payment);
            Booking confirmed = stored();

            service.sold(booking.id(), payment);
            service.refunded(booking.id(), payment);
            service.paymentFailed(booking.id(), "late");

            assertThat(stored()).isEqualTo(confirmed);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.CONFIRMED);
            assertThat(expiries.cancelled).containsExactly(booking.id());
        }

        /** Sonucu beklemeyen rezervasyona gelen sonuç (istek hiç yapılmadı, ya da başka servisin kaydı) atlanır. */
        @Test
        void anOutcomeForABookingNotPayingIsIgnored() {
            Booking pending = service.place(inventory.held(AYSE), AYSE, CONTACT).booking();

            service.sold(pending.id(), payment);
            service.sold(BookingId.newId(NOW.toEpochMilli()), payment);

            assertThat(bookings.findById(pending.id())).contains(pending);
            assertThat(expiries.cancelled).isEmpty();
        }

        /** Okuma ile yazma arasında başkası (süre aşımı işi) kapattı: yazılan kalır, yayın onundur. */
        @Test
        void theConcurrentWriterWins() {
            bookings.beforeUpdate = () -> bookings.rows.put(booking.id(), paying.expired());

            service.sold(booking.id(), payment);

            assertThat(stored().status()).isEqualTo(BookingStatus.EXPIRED);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
            assertThat(expiries.cancelled).isEmpty();
        }
    }

    /** Süre aşımı (ADR-0044). */
    @Nested
    class Expire {

        final Booking booking =
                service.place(inventory.held(AYSE), AYSE, CONTACT).booking();
        final Instant due = booking.expiresAt().plus(EXPIRY.grace());

        Booking stored() {
            return bookings.findById(booking.id()).orElseThrow();
        }

        /** Rezervasyon açılınca tetik kurulur: tutmanın bitişi ve bekleme payı. */
        @Test
        void placingABookingSchedulesItsExpiry() {
            assertThat(expiries.scheduled).containsExactly(Map.entry(booking.id(), due));

            service.place(booking.hold(), AYSE, CONTACT);

            assertThat(expiries.scheduled).hasSize(1);
        }

        @Test
        void aPaidBookingsExpiryIsCancelled() {
            service.pay(booking.id(), AYSE, "card", "k1");
            service.sold(booking.id(), UUID.randomUUID());

            assertThat(expiries.cancelled).containsExactly(booking.id());
        }

        /** Para alınmadı: EXPIRED; ne satış ne iade. */
        @Test
        void anUnpaidBookingExpires() {
            clock.now = due;

            service.expire(booking.id());

            assertThat(stored().status()).isEqualTo(BookingStatus.EXPIRED);
            assertThat(stored().paymentId()).isNull();
            assertThat(inventory.sold).isEmpty();
            assertThat(payments.refunded).isEmpty();
            assertThat(events.published.getLast()).isEqualTo(Map.entry(stored(), due));
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.EXPIRED);
        }

        /** Süre aşımıyla aynı anda başkası yazdı (ödeme isteği): yazma tutmaz, süre aşımının olayı da yazılmaz. */
        @Test
        void aConcurrentWriterBeatsTheExpiry() {
            clock.now = due;
            bookings.beforeUpdate = () -> bookings.rows.put(booking.id(), booking.paying());

            service.expire(booking.id());

            assertThat(stored().status()).isEqualTo(BookingStatus.PAYING);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
        }

        /** Tetik erken çalıştı (düğümün saati): rezervasyon kapanmaz, tetik zamanına taşınır. */
        @Test
        void anEarlyTriggerIsMovedToItsTime() {
            clock.now = booking.expiresAt();
            expiries.scheduled.clear();

            service.expire(booking.id());

            assertThat(stored()).isEqualTo(booking);
            assertThat(expiries.scheduled).containsExactly(Map.entry(booking.id(), due));
            assertThat(payments.activeAsked).isEmpty();
        }

        /** Kapanmış rezervasyona dokunulmaz; tetik ikinci kez çalışsa da (Quartz "en az bir kez") aynı. */
        @Test
        void aClosedBookingIsLeftAlone() {
            service.pay(booking.id(), AYSE, "card", "k1");
            service.sold(booking.id(), UUID.randomUUID());
            Booking paid = stored();
            clock.now = due;

            service.expire(booking.id());
            service.expire(booking.id());

            assertThat(stored()).isEqualTo(paid);
            assertThat(payments.activeAsked).isEmpty();
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.CONFIRMED);
        }

        @Test
        void anUnknownBookingIsIgnored() {
            clock.now = due;

            service.expire(BookingId.newId(NOW.toEpochMilli()));

            assertThat(payments.activeAsked).isEmpty();
        }

        /** Emniyet ağı (ADR-0074): istek yazıldı ama sonuç gelmedi, para alınmamış: EXPIRED. */
        @Test
        void aPayingBookingWithoutAPaymentExpires() {
            service.pay(booking.id(), AYSE, "card", "k1");
            clock.now = due;

            service.expire(booking.id());

            assertThat(stored().status()).isEqualTo(BookingStatus.EXPIRED);
            assertThat(payments.activeAsked).containsExactly(booking.id());
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.EXPIRED);
        }

        /** Emniyet ağı: para alınmış ama satış olayı kayboldu; satış HTTP ile tamamlanır. */
        @Test
        void aPayingBookingWithACapturedPaymentIsSold() {
            service.pay(booking.id(), AYSE, "card", "k1");
            UUID payment = UUID.randomUUID();
            payments.active.put(booking.id(), new ActivePayment(payment, true));
            clock.now = due;

            service.expire(booking.id());

            assertThat(stored().status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(stored().paymentId()).isEqualTo(payment);
            assertThat(inventory.sold).containsExactly(booking.hold().holdId());
            assertThat(counted(kindOf(booking), "confirmed")).isEqualTo(1);
        }

        /** Para alınmış ama rezervasyona yazılamamış (istek satıştan önce yarıda kaldı): satış tamamlanır. */
        @Test
        void aCapturedButUnrecordedPaymentIsCompleted() {
            UUID payment = UUID.randomUUID();
            payments.active.put(booking.id(), new ActivePayment(payment, true));
            clock.now = due;

            service.expire(booking.id());

            assertThat(stored().status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(stored().paymentId()).isEqualTo(payment);
            assertThat(inventory.sold).containsExactly(booking.hold().holdId());
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.CONFIRMED);
        }

        /** Tutma bu arada düştü: inventory satamaz, para iade edilir, FAILED. */
        @Test
        void aCapturedPaymentForALostHoldIsRefunded() {
            UUID payment = UUID.randomUUID();
            payments.active.put(booking.id(), new ActivePayment(payment, true));
            inventory.rejectSale = () -> Booking.holdNotFound(booking.hold());
            clock.now = due;

            service.expire(booking.id());

            assertThat(stored().status()).isEqualTo(BookingStatus.FAILED);
            assertThat(stored().paymentId()).isEqualTo(payment);
            assertThat(payments.refunded).containsExactly(payment);
            assertThat(counted(kindOf(booking), "failed")).isEqualTo(1);
        }

        /** Ödeme sürüyor (sonucu payment'ın takılı ödeme işi yazacak): rezervasyon bekler, tetik sonraya. */
        @Test
        void aPaymentInProgressIsWaitedFor() {
            payments.active.put(booking.id(), new ActivePayment(UUID.randomUUID(), false));
            clock.now = due;

            service.expire(booking.id());

            assertThat(stored()).isEqualTo(booking);
            assertThat(expiries.scheduled).containsExactly(Map.entry(booking.id(), due.plus(EXPIRY.retry())));
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
        }

        @Test
        void anUnreachablePaymentIsRetriedLater() {
            payments.unreachable = new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);
            clock.now = due;

            service.expire(booking.id());

            assertThat(stored()).isEqualTo(booking);
            assertThat(expiries.scheduled).containsExactly(Map.entry(booking.id(), due.plus(EXPIRY.retry())));
        }

        @Test
        void anUnreachableInventoryIsRetriedLater() {
            payments.active.put(booking.id(), new ActivePayment(UUID.randomUUID(), true));
            inventory.unreachable = new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);
            clock.now = due;

            service.expire(booking.id());

            assertThat(stored()).isEqualTo(booking);
            assertThat(payments.refunded).isEmpty();
            assertThat(expiries.scheduled).containsExactly(Map.entry(booking.id(), due.plus(EXPIRY.retry())));
        }
    }

    private static void notFound(Runnable call, String code) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failed -> assertThat(failed.code()).isEqualTo(code));
    }

    /** Bellekte depo; {@link #racing} doluysa ilk yazma "başkası önce yazdı" gibi davranır. */
    static class Bookings implements BookingRepository {

        final Map<BookingId, Booking> rows = new LinkedHashMap<>();

        @Nullable
        Booking racing;

        @Nullable
        Runnable beforeUpdate;

        @Override
        public boolean insert(Booking booking) {
            Booking winner = racing;
            if (winner != null) {
                rows.put(winner.id(), winner);
                racing = null;
                return false;
            }
            if (findByHold(booking.hold().holdId()).isPresent()) {
                return false;
            }
            rows.put(booking.id(), booking);
            return true;
        }

        @Override
        public boolean update(Booking next, BookingStatus expected) {
            Runnable hook = beforeUpdate;
            if (hook != null) {
                beforeUpdate = null;
                hook.run();
            }
            Booking current = rows.get(next.id());
            if (current == null || current.status() != expected) {
                return false;
            }
            rows.put(next.id(), next);
            return true;
        }

        @Override
        public Optional<Booking> findById(BookingId id) {
            return Optional.ofNullable(rows.get(id));
        }

        @Override
        public Optional<Booking> findByHold(UUID holdId) {
            return rows.values().stream()
                    .filter(booking -> booking.hold().holdId().equals(holdId))
                    .findFirst();
        }

        @Override
        public List<Booking> listByCustomer(UUID customerId, @Nullable BookingId after, int limit) {
            return rows.values().stream()
                    .filter(booking -> booking.customerId().equals(customerId))
                    .filter(booking -> after == null || booking.id().value().compareTo(after.value()) > 0)
                    .sorted(Comparator.comparing(booking -> booking.id().value()))
                    .limit(limit)
                    .toList();
        }
    }

    /** Sahte inventory: tuttuğu tutmalar için teklif verir, kimin adına sorulduğunu yazar. */
    static class Inventory implements InventoryHolds {

        final Map<UUID, UUID> holders = new LinkedHashMap<>();
        final List<UUID> asked = new ArrayList<>();
        final List<UUID> sold = new ArrayList<>();

        @Nullable
        Supplier<BusinessException> rejectSale;

        @Nullable
        ApiCallException unreachable;

        HoldRef held(UUID holder) {
            HoldRef hold = new HoldRef.Slot(UUID.randomUUID(), UUID.randomUUID());
            holders.put(hold.holdId(), holder);
            return hold;
        }

        @Override
        public HoldQuote quote(HoldRef hold, UUID holderId) {
            asked.add(holderId);
            if (!holderId.equals(holders.get(hold.holdId()))) {
                throw Booking.holdNotFound(hold);
            }
            return new HoldQuote(hold.holdId(), holderId, ORHAN, PRICE, NOW.plus(Duration.ofMinutes(10)));
        }

        @Override
        public void confirm(HoldRef hold, UUID holderId) {
            ApiCallException down = unreachable;
            if (down != null) {
                throw down;
            }
            Supplier<BusinessException> rejection = rejectSale;
            if (rejection != null) {
                throw rejection.get();
            }
            sold.add(hold.holdId());
        }
    }

    /** Sahte payment: iadeleri ve etkin ödeme sorularını yazar. */
    static class FakePayments implements Payments {

        final List<UUID> refunded = new ArrayList<>();
        final Map<BookingId, ActivePayment> active = new LinkedHashMap<>();
        final List<BookingId> activeAsked = new ArrayList<>();

        @Nullable
        ApiCallException unreachable;

        @Override
        public void refund(UUID paymentId) {
            ApiCallException down = unreachable;
            if (down != null) {
                throw down;
            }
            refunded.add(paymentId);
        }

        @Override
        public Optional<ActivePayment> active(BookingId booking) {
            activeAsked.add(booking);
            ApiCallException down = unreachable;
            if (down != null) {
                throw down;
            }
            return Optional.ofNullable(active.get(booking));
        }
    }

    record Requested(Booking booking, String method, String key, Instant at) {}

    /** Yayınlanan olaylar (ADR-0072): rezervasyonun durumu ve anı, sırayla. */
    static class Events implements BookingEvents {

        final List<Map.Entry<Booking, Instant>> published = new ArrayList<>();
        final List<Requested> requests = new ArrayList<>();
        private final Transactions transactions;

        Events(Transactions transactions) {
            this.transactions = transactions;
        }

        @Override
        public void publish(Booking booking, Instant occurredAt) {
            transactions.requireActive();
            published.add(Map.entry(booking, occurredAt));
        }

        @Override
        public void paymentRequested(Booking booking, String method, String requestKey, Instant occurredAt) {
            transactions.requireActive();
            requests.add(new Requested(booking, method, requestKey, occurredAt));
        }

        List<BookingStatus> statuses() {
            return published.stream().map(event -> event.getKey().status()).toList();
        }
    }

    /**
     * İşlemin sahtesi: geri alamaz, yalnızca içinde olunup olunmadığını bilir. Olay, gerçek outbox gibi (ADR-0075)
     * işlem dışında yazılırsa reddedilir.
     */
    static final class Transactions implements TransactionOperations {

        private boolean active;

        @Override
        public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
            active = true;
            try {
                return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
                active = false;
            }
        }

        void requireActive() {
            if (!active) {
                throw new IllegalStateException("olay işlem dışında yazıldı");
            }
        }
    }

    /** Süre aşımı tetiklerini bellekte tutar. */
    static class Expiries implements BookingExpiries {

        final Map<BookingId, Instant> scheduled = new LinkedHashMap<>();
        final List<BookingId> cancelled = new ArrayList<>();

        @Override
        public void schedule(BookingId id, Instant at) {
            scheduled.put(id, at);
        }

        @Override
        public void cancel(BookingId id) {
            cancelled.add(id);
            scheduled.remove(id);
        }
    }

    /** Testin ilerletebildiği saat. */
    static final class MovableClock extends Clock {

        Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
    /** İş sayacı (ADR-0061): tür ve durum; tekrarlanan istek yeni rezervasyon saymaz. */
    @Test
    void bookingsAreCountedByKindAndStatus() {
        HoldRef hold = inventory.held(AYSE);
        String kind = hold.kind().name().toLowerCase(Locale.ROOT);
        Booking paid = service.place(hold, AYSE, CONTACT).booking();
        service.place(hold, AYSE, CONTACT);
        service.pay(paid.id(), AYSE, "card", "k1");
        service.sold(paid.id(), UUID.randomUUID());
        service.sold(paid.id(), UUID.randomUUID());
        Booking failing = service.place(inventory.held(AYSE), AYSE, CONTACT).booking();
        service.pay(failing.id(), AYSE, "card", "k2");
        service.refunded(failing.id(), UUID.randomUUID());
        Booking expiring = service.place(inventory.held(AYSE), AYSE, CONTACT).booking();
        clock.now = expiring.expiresAt().plus(EXPIRY.grace());
        service.expire(expiring.id());

        assertThat(counted(kind, "created")).isEqualTo(3);
        assertThat(counted(kind, "confirmed")).isEqualTo(1);
        assertThat(counted(kind, "failed")).isEqualTo(1);
        assertThat(counted(kind, "expired")).isEqualTo(1);
    }

    static String kindOf(Booking booking) {
        return booking.hold().kind().name().toLowerCase(Locale.ROOT);
    }

    long counted(String kind, String status) {
        Attributes expected = Attributes.of(BookingMetrics.KIND, kind, BookingMetrics.OUTCOME, status);
        return reader.collectAllMetrics().stream()
                .filter(metric -> metric.getName().equals(BookingMetrics.INSTRUMENT))
                .flatMap(metric -> metric.getLongSumData().getPoints().stream())
                .filter(point -> point.getAttributes().equals(expected))
                .mapToLong(point -> point.getValue())
                .sum();
    }
}
