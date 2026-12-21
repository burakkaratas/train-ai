package com.reservation.booking.application.service;

import static com.reservation.booking.application.service.BookingServiceTest.AYSE;
import static com.reservation.booking.application.service.BookingServiceTest.NOW;
import static com.reservation.booking.application.service.BookingServiceTest.ORHAN;
import static com.reservation.booking.application.service.BookingServiceTest.PRICE;
import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.service.BookingServiceTest.Bookings;
import com.reservation.booking.application.service.BookingServiceTest.FakePayments;
import com.reservation.booking.application.service.BookingServiceTest.Inventory;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.HoldRef;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/** Eski rezervasyonların sağlayıcısı (ADR-0057): ne doldurulur, hangi sırayla, ne beklenir. */
class ProviderBackfillServiceTest {

    static final UUID ZEYNEP = UUID.randomUUID();

    final Bookings bookings = new Bookings();
    final Inventory inventory = new Inventory();
    final FakePayments payments = new FakePayments();
    final ProviderBackfillService backfill = new ProviderBackfillService(bookings, inventory, payments);

    /** Kimlikler artan sırada: sayfalar kimlik sırasıyla okunur. */
    private final AtomicLong millis = new AtomicLong(NOW.toEpochMilli());

    @Test
    void aClosedBookingGetsTheProviderOfItsPlaceAndSoDoItsPayments() {
        UUID event = UUID.randomUUID();
        UUID room = UUID.randomUUID();
        inventory.providers.put(event, ORHAN);
        inventory.providers.put(room, ZEYNEP);
        Booking slot = old(new HoldRef.Slot(event, UUID.randomUUID()), BookingStatus.EXPIRED, null);
        Booking quantity = old(new HoldRef.Quantity(event, "A", UUID.randomUUID()), BookingStatus.CONFIRMED, pay());
        Booking range = old(new HoldRef.Range(room, UUID.randomUUID()), BookingStatus.FAILED, pay());

        assertThat(backfill.fillProviders()).isEqualTo(3);

        assertThat(provider(slot)).isEqualTo(ORHAN);
        assertThat(provider(quantity)).isEqualTo(ORHAN);
        assertThat(provider(range)).isEqualTo(ZEYNEP);
        // Ödemesi olmayan rezervasyon da sorulur: reddedilen ödemeler rezervasyonda yazılı değil.
        assertThat(payments.assigned)
                .containsEntry(slot.id(), ORHAN)
                .containsEntry(quantity.id(), ORHAN)
                .containsEntry(range.id(), ZEYNEP);
        // Aynı etkinlik bir turda bir kez sorulur; sayfadaki yerler paralel sorulur, sıra belirsiz (ADR-0065).
        assertThat(inventory.placesAsked).containsExactlyInAnyOrder(event, room);
        assertThat(backfill.fillProviders()).isZero();
    }

    /**
     * Structured Concurrency (JEP 505, ADR-0065): sayfadaki yerler bir kapsamın alt görevleri olarak paralel sorulur. Bir
     * soru düşünce (inventory'ye ulaşılamıyor) kardeşleri iptal edilir: takılan soru kesilir, tur onun zaman aşımını
     * beklemeden yarıda kalır ve hiçbir rezervasyon yazılmaz. Kapsam kapanırken kesilen alt görevin bitmesini bekler.
     */
    @Test
    void aFailedLookupCancelsItsSiblingsAndEndsTheRun() {
        UUID slow = UUID.randomUUID();
        UUID broken = UUID.randomUUID();
        Booking waiting = old(new HoldRef.Slot(slow, UUID.randomUUID()), BookingStatus.EXPIRED, null);
        Booking failing = old(new HoldRef.Slot(broken, UUID.randomUUID()), BookingStatus.EXPIRED, null);
        var interrupted = new CountDownLatch(1);
        Inventory hanging = new Inventory() {
            @Override
            public Optional<UUID> providerOf(HoldRef hold) {
                if (hold instanceof HoldRef.Slot slot && slot.eventId().equals(broken)) {
                    throw new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);
                }
                try {
                    Thread.sleep(Duration.ofSeconds(30));
                } catch (InterruptedException cancelled) {
                    interrupted.countDown();
                    Thread.currentThread().interrupt();
                }
                return Optional.of(ORHAN);
            }
        };
        ProviderBackfillService racing = new ProviderBackfillService(bookings, hanging, payments);

        long start = System.nanoTime();
        assertThat(racing.fillProviders()).isZero();

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
        assertThat(interrupted.getCount()).as("takılan soru kesildi").isZero();
        assertThat(provider(waiting)).isNull();
        assertThat(provider(failing)).isNull();
        assertThat(payments.assigned).isEmpty();
    }

    /** Ödeme bekleyen eski rezervasyona yeni bir ödeme açılabilir: kapanınca, ödemeleriyle birlikte doldurulur. */
    @Test
    void aPendingBookingWaits() {
        UUID event = UUID.randomUUID();
        inventory.providers.put(event, ORHAN);
        Booking pending = old(new HoldRef.Slot(event, UUID.randomUUID()), BookingStatus.PENDING_PAYMENT, null);

        assertThat(backfill.fillProviders()).isZero();

        assertThat(provider(pending)).isNull();
        assertThat(inventory.placesAsked).isEmpty();
    }

    /**
     * payment'a ulaşılamazsa rezervasyon da yazılmaz: rezervasyonun satırı "doldu" işaretidir, yazılsaydı ödemeleri bir
     * daha sorulmazdı. Tur yarıda kalır, sonraki tur ikisini birlikte yazar.
     */
    @Test
    void anUnreachablePaymentLeavesTheBookingForTheNextRun() {
        UUID event = UUID.randomUUID();
        inventory.providers.put(event, ORHAN);
        Booking first = old(new HoldRef.Slot(event, UUID.randomUUID()), BookingStatus.EXPIRED, null);
        Booking second = old(new HoldRef.Slot(event, UUID.randomUUID()), BookingStatus.EXPIRED, null);
        payments.unreachable = new ApiCallException(PlatformErrorCodes.DOWNSTREAM_UNREACHABLE, (Throwable) null);

        assertThat(backfill.fillProviders()).isZero();

        assertThat(provider(first)).isNull();
        assertThat(provider(second)).isNull();
        // Yarıda kaldı: ikinci rezervasyon için payment yeniden beklenmedi.
        assertThat(inventory.placesAsked).containsExactly(event);

        payments.unreachable = null;
        assertThat(backfill.fillProviders()).isEqualTo(2);
        assertThat(provider(first)).isEqualTo(ORHAN);
        assertThat(payments.assigned).containsEntry(first.id(), ORHAN).containsEntry(second.id(), ORHAN);
    }

    /** Yeri inventory'de olmayan rezervasyon boş kalır, gerisi doldurulur. */
    @Test
    void aBookingWhosePlaceIsGoneStaysEmpty() {
        UUID gone = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        inventory.providers.put(event, ORHAN);
        Booking orphan = old(new HoldRef.Slot(gone, UUID.randomUUID()), BookingStatus.EXPIRED, null);
        Booking kept = old(new HoldRef.Slot(event, UUID.randomUUID()), BookingStatus.EXPIRED, null);

        assertThat(backfill.fillProviders()).isEqualTo(1);

        assertThat(provider(orphan)).isNull();
        assertThat(provider(kept)).isEqualTo(ORHAN);
        assertThat(payments.assigned).doesNotContainKey(orphan.id());
    }

    /** Bir tur bütün eski rezervasyonları gezer: sayfa sınırından fazlası da. */
    @Test
    void aRunGoesThroughEveryPage() {
        UUID event = UUID.randomUUID();
        inventory.providers.put(event, ORHAN);
        for (int i = 0; i < ProviderBackfillService.PAGE + 1; i++) {
            old(new HoldRef.Slot(event, UUID.randomUUID()), BookingStatus.EXPIRED, null);
        }

        assertThat(backfill.fillProviders()).isEqualTo(ProviderBackfillService.PAGE + 1);
        assertThat(bookings.rows.values()).allMatch(booking -> ORHAN.equals(booking.providerId()));
    }

    /** Sağlayıcısı zaten yazılmış rezervasyona dokunulmaz. */
    @Test
    void aBookingWithAProviderIsLeftAlone() {
        UUID event = UUID.randomUUID();
        Booking booking = new Booking(
                BookingId.newId(millis.incrementAndGet()),
                AYSE,
                ZEYNEP,
                new HoldRef.Slot(event, UUID.randomUUID()),
                PRICE,
                BookingStatus.EXPIRED,
                NOW,
                NOW,
                null);
        bookings.rows.put(booking.id(), booking);

        assertThat(backfill.fillProviders()).isZero();
        assertThat(inventory.placesAsked).isEmpty();
        assertThat(provider(booking)).isEqualTo(ZEYNEP);
    }

    /**
     * Okumayla yazma arasında satırı başkası doldurduysa (iki pod'da aynı tur) yazma sayılmaz: koşullu {@code update}
     * satır bulmaz, sayaç yalnızca bu turun yazdıklarını gösterir.
     */
    @Test
    void aBookingFilledMeanwhileIsNotCounted() {
        UUID event = UUID.randomUUID();
        inventory.providers.put(event, ORHAN);
        Booking booking = old(new HoldRef.Slot(event, UUID.randomUUID()), BookingStatus.EXPIRED, null);
        ProviderBackfillService racing = new ProviderBackfillService(
                new Bookings() {
                    @Override
                    public List<Booking> findWithoutProvider(@Nullable BookingId after, int limit) {
                        List<Booking> page = bookings.findWithoutProvider(after, limit);
                        page.forEach(row -> bookings.assignProvider(row.id(), ZEYNEP));
                        return page;
                    }

                    @Override
                    public boolean assignProvider(BookingId id, UUID providerId) {
                        return bookings.assignProvider(id, providerId);
                    }
                },
                inventory,
                payments);

        assertThat(racing.fillProviders()).isZero();
        assertThat(provider(booking)).isEqualTo(ZEYNEP);
    }

    /** step-05.15'ten önce yazılmış bir satır: sağlayıcı yok. */
    private Booking old(HoldRef hold, BookingStatus status, @Nullable UUID payment) {
        Booking booking = new Booking(
                BookingId.newId(millis.incrementAndGet()),
                AYSE,
                null,
                hold,
                PRICE,
                status,
                NOW.plus(Duration.ofMinutes(10)),
                NOW,
                payment);
        bookings.rows.put(booking.id(), booking);
        return booking;
    }

    private static UUID pay() {
        return UUID.randomUUID();
    }

    private @Nullable UUID provider(Booking booking) {
        return Objects.requireNonNull(bookings.rows.get(booking.id())).providerId();
    }
}
