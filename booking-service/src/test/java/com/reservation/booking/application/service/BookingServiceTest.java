package com.reservation.booking.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.booking.application.port.in.BookingCommands.Placement;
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
import com.reservation.booking.domain.Money;
import com.reservation.booking.domain.StatusTotal;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.error.BusinessException;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.metrics.SdkMeterProvider;
import io.opentelemetry.sdk.testing.exporter.InMemoryMetricReader;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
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
            new BookingExpiryProperties(Duration.ofMinutes(1), Duration.ofSeconds(10), 2);

    final Transactions transactions = new Transactions();
    final Events events = new Events(transactions);
    final MovableClock clock = new MovableClock();
    final InMemoryMetricReader reader = InMemoryMetricReader.create();
    final OpenTelemetrySdk openTelemetry = OpenTelemetrySdk.builder()
            .setMeterProvider(
                    SdkMeterProvider.builder().registerMetricReader(reader).build())
            .build();
    final BookingService service = new BookingService(
            bookings, inventory, EXPIRY, clock, new BookingMetrics(openTelemetry), events, transactions);

    /** Günün toplamları (ADR-0087): gün UTC'de, yarım açık aralık; repository'nin yanıtı olduğu gibi döner. */
    @Test
    void dailyTotalsCoverTheUtcDay() {
        StatusTotal confirmed = new StatusTotal(BookingStatus.CONFIRMED, "TRY", 3, new BigDecimal("1800.00"));
        bookings.totals = List.of(confirmed);

        List<StatusTotal> totals = service.dailyTotals(LocalDate.of(2026, 12, 23));

        assertThat(totals).containsExactly(confirmed);
        assertThat(bookings.totalsFrom).isEqualTo(Instant.parse("2026-12-23T00:00:00Z"));
        assertThat(bookings.totalsTo).isEqualTo(Instant.parse("2026-12-24T00:00:00Z"));
    }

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

        BookingPage first = service.list(null, 2, false, AYSE);
        assertThat(first.items()).containsExactlyElementsOf(placed.subList(0, 2));
        assertThat(first.next()).isEqualTo(placed.get(1).id());
        BookingPage last = service.list(first.next(), 2, false, AYSE);
        assertThat(last.items()).containsExactly(placed.get(2));
        assertThat(last.next()).isNull();
        assertThat(service.list(null, 3, false, AYSE).next()).isNull();

        BookingPage newest = service.list(null, 2, true, AYSE);
        assertThat(newest.items()).containsExactly(placed.get(2), placed.get(1));
        assertThat(service.list(newest.next(), 2, true, AYSE).items()).containsExactly(placed.get(0));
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

    /** Ödemenin sonucu, saga'nın komutlarından (ADR-0076). */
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
        }

        /** inventory satamadı, payment iade etti: FAILED. */
        @Test
        void aRefundedPaymentFailsTheBooking() {
            service.refunded(booking.id(), payment);

            assertThat(stored().status()).isEqualTo(BookingStatus.FAILED);
            assertThat(stored().paymentId()).isEqualTo(payment);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.FAILED);
        }

        /** Ret: rezervasyon yeniden ödeme bekler, nedeni yazılır; tetik yerinde, olay yok. */
        @Test
        void aDeclinedPaymentReopensTheBooking() {
            service.paymentFailed(booking.id(), "INSUFFICIENT_FUNDS");

            assertThat(stored().status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
            assertThat(stored().paymentFailure()).isEqualTo("INSUFFICIENT_FUNDS");
            assertThat(stored().paymentId()).isNull();
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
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
        }

        /** Sonucu beklemeyen rezervasyona gelen sonuç (istek hiç yapılmadı, ya da başka servisin kaydı) atlanır. */
        @Test
        void anOutcomeForABookingNotPayingIsIgnored() {
            Booking pending = service.place(inventory.held(AYSE), AYSE, CONTACT).booking();

            service.sold(pending.id(), payment);
            service.sold(BookingId.newId(NOW.toEpochMilli()), payment);

            assertThat(bookings.findById(pending.id())).contains(pending);
        }

        /** Okuma ile yazma arasında başkası (aynı sagadan tekrar gelen komut) yazdı: yazılan kalır, yayın onundur. */
        @Test
        void theConcurrentWriterWins() {
            bookings.beforeUpdate = () -> bookings.rows.put(booking.id(), paying.failed(payment));

            service.sold(booking.id(), payment);

            assertThat(stored().status()).isEqualTo(BookingStatus.FAILED);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
        }
    }

    /** İptal (ADR-0094): müşterinin isteği, saga'nın sonucu, sağlayıcının katalog olayı. */
    @Nested
    class Cancel {

        final UUID payment = UUID.randomUUID();
        final Booking confirmed = confirmed(inventory.held(AYSE));

        Booking confirmed(HoldRef hold) {
            Booking booking = service.place(hold, AYSE, CONTACT).booking();
            service.pay(booking.id(), AYSE, "card", UUID.randomUUID().toString());
            service.sold(booking.id(), payment);
            return bookings.findById(booking.id()).orElseThrow();
        }

        Booking stored(Booking booking) {
            return bookings.findById(booking.id()).orElseThrow();
        }

        /** İstek CANCELLING yazar ve rezervasyonun yeni halini (nedeniyle, ödemesiyle, yeni sürümüyle) yayınlar. */
        @Test
        void cancellingWritesTheRequestAndPublishesIt() {
            clock.now = NOW.plusSeconds(30);

            Booking cancelling = service.cancel(confirmed.id(), AYSE, ExpectedVersion.any());

            assertThat(cancelling.status()).isEqualTo(BookingStatus.CANCELLING);
            assertThat(cancelling.cancellation()).isEqualTo(CancellationReason.CUSTOMER);
            assertThat(cancelling.paymentId()).isEqualTo(payment);
            assertThat(cancelling.version()).isEqualTo(confirmed.version() + 1);
            assertThat(stored(confirmed)).isEqualTo(cancelling);
            assertThat(events.published.getLast()).isEqualTo(Map.entry(cancelling, NOW.plusSeconds(30)));
        }

        /** If-Match (ADR-0028): istemcinin gördüğü sürüm tutmazsa 412, hiçbir şey yazılmaz. */
        @Test
        void aStaleVersionIsNotCancelled() {
            assertThatThrownBy(() -> service.cancel(
                            confirmed.id(), AYSE, ExpectedVersion.oneOf(java.util.Set.of(confirmed.version() - 1))))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.reason()).isEqualTo(BusinessException.Reason.PRECONDITION_FAILED));
            assertThat(stored(confirmed)).isEqualTo(confirmed);

            service.cancel(confirmed.id(), AYSE, ExpectedVersion.oneOf(java.util.Set.of(confirmed.version())));

            assertThat(stored(confirmed).status()).isEqualTo(BookingStatus.CANCELLING);
        }

        /** Onaylı olmayan rezervasyon 409; iptali süren de ikinci kez iptal edilmez. */
        @Test
        void onlyAConfirmedBookingIsCancelled() {
            Booking pending = service.place(inventory.held(AYSE), AYSE, CONTACT).booking();
            service.cancel(confirmed.id(), AYSE, ExpectedVersion.any());

            for (BookingId id : List.of(pending.id(), confirmed.id())) {
                assertThatThrownBy(() -> service.cancel(id, AYSE, ExpectedVersion.any()))
                        .isInstanceOfSatisfying(
                                BusinessException.class,
                                e -> assertThat(e.code()).isEqualTo("BKG-BUS-0008"));
            }
            assertThat(events.statuses()).containsOnlyOnce(BookingStatus.CANCELLING);
        }

        /** Başkasının rezervasyonu "yok". */
        @Test
        void onlyTheCustomerCancels() {
            assertThatThrownBy(() -> service.cancel(confirmed.id(), JOHN, ExpectedVersion.any()))
                    .isInstanceOfSatisfying(
                            BusinessException.class, e -> assertThat(e.code()).isEqualTo("BKG-BUS-0003"));
        }

        /** Saga: satış geri alındı, para iade edildi: CANCELLED, ödeme ve neden kalır, olay ve metrik. */
        @Test
        void aRefundedCancellationCancelsTheBooking() {
            service.cancel(confirmed.id(), AYSE, ExpectedVersion.any());

            service.cancelled(confirmed.id(), payment);

            Booking cancelled = stored(confirmed);
            assertThat(cancelled.status()).isEqualTo(BookingStatus.CANCELLED);
            assertThat(cancelled.paymentId()).isEqualTo(payment);
            assertThat(cancelled.cancellation()).isEqualTo(CancellationReason.CUSTOMER);
            assertThat(events.statuses())
                    .containsExactly(
                            BookingStatus.PENDING_PAYMENT,
                            BookingStatus.CONFIRMED,
                            BookingStatus.CANCELLING,
                            BookingStatus.CANCELLED);
            assertThat(counted("slot", "cancelled")).isEqualTo(1);
        }

        /** Saga: inventory reddetti: rezervasyon onaya döner, neden silinir; olay CANCEL_REJECTED (durumdan değil). */
        @Test
        void aRejectedCancellationKeepsTheBooking() {
            service.cancel(confirmed.id(), AYSE, ExpectedVersion.any());

            service.kept(confirmed.id(), "INV-BUS-0021");

            Booking kept = stored(confirmed);
            assertThat(kept.status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(kept.cancellation()).isNull();
            assertThat(kept.version()).isEqualTo(confirmed.version() + 2);
            assertThat(events.statuses())
                    .containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.CONFIRMED, BookingStatus.CANCELLING);
            assertThat(events.rejections).singleElement().satisfies(rejected -> {
                assertThat(rejected.booking()).isEqualTo(kept);
                assertThat(rejected.reason()).isEqualTo("INV-BUS-0021");
            });
            service.cancel(confirmed.id(), AYSE, ExpectedVersion.any());
            assertThat(stored(confirmed).status()).isEqualTo(BookingStatus.CANCELLING);
        }

        /** Komut en az bir kez gelir: iptali sürmeyen rezervasyona dokunmaz. */
        @Test
        void aRepeatedCancellationOutcomeIsIgnored() {
            service.cancelled(confirmed.id(), payment);
            service.kept(confirmed.id(), "INV-BUS-0021");
            assertThat(stored(confirmed)).isEqualTo(confirmed);

            service.cancel(confirmed.id(), AYSE, ExpectedVersion.any());
            service.cancelled(confirmed.id(), payment);
            Booking cancelled = stored(confirmed);
            service.cancelled(confirmed.id(), payment);
            service.kept(confirmed.id(), "late");

            assertThat(stored(confirmed)).isEqualTo(cancelled);
            assertThat(events.rejections).isEmpty();
        }

        /** Sağlayıcının iptali: etkinliğin onaylı rezervasyonları sayfa sayfa iptale girer; öbürleri kalır. */
        @Test
        void aCancelledEventCancelsItsConfirmedBookingsInPages() {
            UUID event = UUID.randomUUID();
            List<Booking> onEvent = new ArrayList<>();
            for (int i = 0; i < BookingService.CANCELLATION_BATCH + 1; i++) {
                onEvent.add(confirmed(inventory.heldOn(AYSE, event)));
            }
            Booking pendingOnEvent =
                    service.place(inventory.heldOn(AYSE, event), AYSE, CONTACT).booking();
            Booking otherEvent = confirmed(inventory.held(AYSE));

            assertThat(service.eventCancelled(event)).isEqualTo(onEvent.size());

            for (Booking booking : onEvent) {
                Booking cancelling = stored(booking);
                assertThat(cancelling.status()).isEqualTo(BookingStatus.CANCELLING);
                assertThat(cancelling.cancellation()).isEqualTo(CancellationReason.EVENT_CANCELLED);
                assertThat(cancelling.paymentId()).isEqualTo(payment);
            }
            assertThat(stored(pendingOnEvent)).isEqualTo(pendingOnEvent);
            assertThat(stored(otherEvent)).isEqualTo(otherEvent);
            assertThat(stored(confirmed)).isEqualTo(confirmed);
            assertThat(events.statuses().stream()
                            .filter(status -> status == BookingStatus.CANCELLING)
                            .count())
                    .isEqualTo(onEvent.size());
            assertThat(service.eventCancelled(event)).isZero();
        }

        /** Kaynağın kapatılması: aralık rezervasyonları. */
        @Test
        void aClosedResourceCancelsItsConfirmedRangeBookings() {
            UUID resource = UUID.randomUUID();
            Booking onResource = confirmed(inventory.heldAt(AYSE, resource));
            Booking elsewhere = confirmed(inventory.heldAt(AYSE, UUID.randomUUID()));

            assertThat(service.resourceClosed(resource)).isEqualTo(1);

            assertThat(stored(onResource).status()).isEqualTo(BookingStatus.CANCELLING);
            assertThat(stored(onResource).cancellation()).isEqualTo(CancellationReason.RESOURCE_CLOSED);
            assertThat(stored(elsewhere)).isEqualTo(elsewhere);
        }
    }

    /** Süre aşımı taraması (ADR-0044, #65). */
    @Nested
    class Expire {

        final Booking booking =
                service.place(inventory.held(AYSE), AYSE, CONTACT).booking();
        final Instant due = booking.expiresAt().plus(EXPIRY.grace());

        Booking stored() {
            return bookings.findById(booking.id()).orElseThrow();
        }

        /** Para alınmadı: EXPIRED; ne satış ne iade. */
        @Test
        void anUnpaidBookingExpires() {
            clock.now = due;

            assertThat(service.expireDue()).isEqualTo(1);

            assertThat(stored().status()).isEqualTo(BookingStatus.EXPIRED);
            assertThat(stored().paymentId()).isNull();
            assertThat(events.published.getLast()).isEqualTo(Map.entry(stored(), due));
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.EXPIRED);
        }

        /** Bekleme payı dolmadan tarama dokunmaz. */
        @Test
        void aBookingWithinItsGraceIsLeftOpen() {
            clock.now = due.minusMillis(1);

            assertThat(service.expireDue()).isZero();

            assertThat(stored()).isEqualTo(booking);
        }

        /** Süre aşımıyla aynı anda başkası yazdı (ödeme isteği): yazma tutmaz, süre aşımının olayı da yazılmaz. */
        @Test
        void aConcurrentWriterBeatsTheExpiry() {
            clock.now = due;
            bookings.beforeUpdate = () -> bookings.rows.put(booking.id(), booking.paying());

            assertThat(service.expireDue()).isZero();

            assertThat(stored().status()).isEqualTo(BookingStatus.PAYING);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
        }

        /** Kapanmış rezervasyona dokunulmaz; tarama ikinci kez çalışsa da aynı. */
        @Test
        void aClosedBookingIsLeftAlone() {
            service.pay(booking.id(), AYSE, "card", "k1");
            service.sold(booking.id(), UUID.randomUUID());
            Booking paid = stored();
            clock.now = due;

            service.expireDue();
            service.expireDue();

            assertThat(stored()).isEqualTo(paid);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.CONFIRMED);
        }

        /** Sonucu saga yazar (ADR-0076): PAYING rezervasyona dokunulmaz. */
        @Test
        void aPayingBookingIsLeftToTheSaga() {
            service.pay(booking.id(), AYSE, "card", "k1");
            Booking paying = stored();
            clock.now = due;

            assertThat(service.expireDue()).isZero();

            assertThat(stored()).isEqualTo(paying);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT);
        }

        /** Saga parayı alamadı, rezervasyon tutmanın bitişinden sonra yeniden açıldı: sonraki tur kapatır. */
        @Test
        void aBookingReopenedAfterItsHoldEndedExpiresOnTheNextScan() {
            service.pay(booking.id(), AYSE, "card", "k1");
            clock.now = due;
            service.expireDue();
            service.paymentFailed(booking.id(), "INSUFFICIENT_FUNDS");

            assertThat(service.expireDue()).isEqualTo(1);

            assertThat(stored().status()).isEqualTo(BookingStatus.EXPIRED);
            assertThat(counted(kindOf(booking), "expired")).isEqualTo(1);
            assertThat(events.statuses()).containsExactly(BookingStatus.PENDING_PAYMENT, BookingStatus.EXPIRED);
        }

        /** Sayfa ({@code batch} = 2) dolu geldikçe sonraki okunur: beş rezervasyon tek turda kapanır. */
        @Test
        void aScanClosesEveryDueBookingPageByPage() {
            for (int i = 0; i < 4; i++) {
                service.place(inventory.held(AYSE), AYSE, CONTACT);
            }
            clock.now = due;

            assertThat(service.expireDue()).isEqualTo(5);

            assertThat(bookings.rows.values()).allMatch(row -> row.status() == BookingStatus.EXPIRED);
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
        public List<BookingId> findConfirmedByEvent(UUID eventId, int limit) {
            return confirmed(booking -> eventId.equals(eventOf(booking.hold())), limit);
        }

        @Override
        public List<BookingId> findConfirmedByResource(UUID resourceId, int limit) {
            return confirmed(
                    booking -> booking.hold() instanceof HoldRef.Range range
                            && range.resourceId().equals(resourceId),
                    limit);
        }

        private List<BookingId> confirmed(java.util.function.Predicate<Booking> target, int limit) {
            return rows.values().stream()
                    .filter(booking -> booking.status() == BookingStatus.CONFIRMED)
                    .filter(target)
                    .sorted(Comparator.comparing(booking -> booking.id().value()))
                    .limit(limit)
                    .map(Booking::id)
                    .toList();
        }

        private static @Nullable UUID eventOf(HoldRef hold) {
            return switch (hold) {
                case HoldRef.Slot slot -> slot.eventId();
                case HoldRef.Quantity quantity -> quantity.eventId();
                case HoldRef.Range _ -> null;
            };
        }

        @Override
        public List<BookingId> findDue(Instant expiredBefore, int limit) {
            return rows.values().stream()
                    .filter(booking -> booking.status() == BookingStatus.PENDING_PAYMENT)
                    .filter(booking -> !booking.expiresAt().isAfter(expiredBefore))
                    .sorted(Comparator.comparing(Booking::expiresAt))
                    .limit(limit)
                    .map(Booking::id)
                    .toList();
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
        public List<Booking> listByCustomer(
                UUID customerId, @Nullable BookingId after, int limit, boolean newestFirst) {
            Comparator<Booking> order =
                    Comparator.comparing(booking -> booking.id().value());
            Comparator<Booking> wanted = newestFirst ? order.reversed() : order;
            return rows.values().stream()
                    .filter(booking -> booking.customerId().equals(customerId))
                    .filter(booking -> after == null
                            || Integer.signum(booking.id().value().compareTo(after.value())) == (newestFirst ? -1 : 1))
                    .sorted(wanted)
                    .limit(limit)
                    .toList();
        }

        @Nullable
        Instant totalsFrom;

        @Nullable
        Instant totalsTo;

        List<StatusTotal> totals = List.of();

        @Override
        public List<StatusTotal> totalsOpenedBetween(Instant from, Instant to) {
            totalsFrom = from;
            totalsTo = to;
            return totals;
        }
    }

    /** Sahte inventory: tuttuğu tutmalar için teklif verir, kimin adına sorulduğunu yazar. */
    static class Inventory implements InventoryHolds {

        final Map<UUID, UUID> holders = new LinkedHashMap<>();
        final List<UUID> asked = new ArrayList<>();

        HoldRef held(UUID holder) {
            return heldOn(holder, UUID.randomUUID());
        }

        HoldRef heldOn(UUID holder, UUID event) {
            return remember(new HoldRef.Slot(event, UUID.randomUUID()), holder);
        }

        HoldRef heldAt(UUID holder, UUID resource) {
            return remember(new HoldRef.Range(resource, UUID.randomUUID()), holder);
        }

        private HoldRef remember(HoldRef hold, UUID holder) {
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
    }

    record Requested(Booking booking, String method, String key, Instant at) {}

    record Rejected(Booking booking, String reason, Instant at) {}

    /** Yayınlanan olaylar (ADR-0072): rezervasyonun durumu ve anı, sırayla. */
    static class Events implements BookingEvents {

        final List<Map.Entry<Booking, Instant>> published = new ArrayList<>();
        final List<Requested> requests = new ArrayList<>();
        final List<Rejected> rejections = new ArrayList<>();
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

        @Override
        public void cancellationRejected(Booking booking, String reason, Instant occurredAt) {
            transactions.requireActive();
            rejections.add(new Rejected(booking, reason, occurredAt));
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
        service.expireDue();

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
