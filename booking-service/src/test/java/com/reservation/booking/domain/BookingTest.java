package com.reservation.booking.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.SystemException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BookingTest {

    static final Instant NOW = Instant.parse("2026-12-18T10:00:00.123456789Z");
    static final UUID CUSTOMER = UUID.randomUUID();
    static final UUID PROVIDER = UUID.randomUUID();
    static final HoldRef HOLD = new HoldRef.Slot(UUID.randomUUID(), UUID.randomUUID());
    static final Money PRICE = Money.of(new BigDecimal("750.00"), "TRY");
    static final Instant EXPIRES = NOW.plus(Duration.ofMinutes(10));

    @Test
    void aBookingTakesThePriceAndTheExpiryOfTheQuote() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));

        assertThat(booking.providerId()).isEqualTo(PROVIDER);
        assertThat(booking.price()).isEqualTo(PRICE);
        assertThat(booking.expiresAt()).isEqualTo(EXPIRES);
        assertThat(booking.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(booking.createdAt()).isEqualTo(Instant.parse("2026-12-18T10:00:00.123456Z"));
    }

    @Test
    void aQuoteOfAnotherHoldOrCustomerOpensNothing() {
        notFound(new HoldQuote(UUID.randomUUID(), CUSTOMER, PROVIDER, PRICE, EXPIRES));
        notFound(new HoldQuote(HOLD.holdId(), UUID.randomUUID(), PROVIDER, PRICE, EXPIRES));
    }

    @Test
    void aPendingBookingExpiresWithItsHold() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));

        assertThat(booking.statusAt(EXPIRES.minusNanos(1))).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(booking.statusAt(EXPIRES)).isEqualTo(BookingStatus.EXPIRED);
        Booking expired = new Booking(
                booking.id(),
                CUSTOMER,
                PROVIDER,
                HOLD,
                PRICE,
                BookingStatus.EXPIRED,
                EXPIRES,
                booking.createdAt(),
                null,
                Contact.NONE,
                null,
                null,
                2,
                null);
        assertThat(expired.statusAt(NOW)).isEqualTo(BookingStatus.EXPIRED);
    }

    /** Süre aşımı işi (ADR-0044) yalnızca ödeme bekleyen rezervasyonu düşürür; ödemesi olmaz. */
    @Test
    void onlyAPendingBookingIsWrittenExpired() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));

        Booking expired = booking.expired();

        assertThat(expired.status()).isEqualTo(BookingStatus.EXPIRED);
        assertThat(expired.paymentId()).isNull();
        assertThat(expired)
                .usingRecursiveComparison()
                .ignoringFields("status", "version")
                .isEqualTo(booking);
        assertThatThrownBy(expired::expired).isInstanceOf(SystemException.class);
        assertThatThrownBy(() -> booking.paying().confirmed(UUID.randomUUID()).expired())
                .isInstanceOf(SystemException.class);
        // Sonucu beklenen düşmez: onu saga yazar (ADR-0076).
        assertThatThrownBy(() -> booking.paying().expired()).isInstanceOf(SystemException.class);
    }

    /** Ödeme isteği (ADR-0074): PAYING; ret yeniden ödeme bekletir ve nedenini taşır, yeni istek nedeni siler. */
    @Test
    void aPaymentRequestAwaitsItsOutcome() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));

        Booking paying = booking.paying();
        Booking declined = paying.paymentFailed("INSUFFICIENT_FUNDS");

        assertThat(paying.status()).isEqualTo(BookingStatus.PAYING);
        assertThat(paying.isOpen()).isTrue();
        // Tutma düştü ama sonuç gelmedi: PAYING kalır, sonucu saga yazar.
        assertThat(paying.statusAt(EXPIRES.plusSeconds(1))).isEqualTo(BookingStatus.PAYING);
        notPayable(paying, NOW, BookingStatus.PAYING);
        assertThat(declined.status()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(declined.paymentFailure()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(declined.paymentId()).isNull();
        assertThat(declined.paying().paymentFailure()).isNull();
        assertThatThrownBy(paying::paying).isInstanceOf(SystemException.class);
        assertThatThrownBy(() -> booking.paymentFailed("late")).isInstanceOf(SystemException.class);
        assertThatThrownBy(() -> paying.confirmed(UUID.randomUUID()).paymentFailed("late"))
                .isInstanceOf(SystemException.class);
    }

    /** Ödenmiş ya da düşmüş rezervasyon kapalıdır: sonucu yazılmaz. Sonuç yalnızca PAYING rezervasyona yazılır. */
    @Test
    void aClosedBookingTakesNoOutcome() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));
        UUID payment = UUID.randomUUID();

        Booking paying = booking.paying();
        for (Booking closed : new Booking[] {booking.expired(), paying.confirmed(payment), paying.failed(payment)}) {
            assertThat(closed.isOpen()).isFalse();
            assertThatThrownBy(() -> closed.confirmed(payment)).isInstanceOf(SystemException.class);
            assertThatThrownBy(() -> closed.failed(payment)).isInstanceOf(SystemException.class);
        }
        assertThat(booking.isOpen()).isTrue();
        assertThatThrownBy(() -> booking.confirmed(payment)).isInstanceOf(SystemException.class);
        assertThatThrownBy(() -> booking.failed(payment)).isInstanceOf(SystemException.class);
    }

    @Test
    void aPendingBookingIsPayableUntilItsHoldExpires() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));

        booking.requirePayable(EXPIRES.minusNanos(1));
        notPayable(booking, EXPIRES, BookingStatus.EXPIRED);
    }

    @Test
    void aPaidBookingKeepsItsPaymentAndIsNotPaidAgain() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));
        UUID payment = UUID.randomUUID();

        Booking confirmed = booking.paying().confirmed(payment);
        Booking failed = booking.paying().failed(payment);

        assertThat(confirmed.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(confirmed.paymentId()).isEqualTo(payment);
        assertThat(confirmed.statusAt(EXPIRES.plusSeconds(1))).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(confirmed)
                .usingRecursiveComparison()
                .ignoringFields("status", "paymentId", "version")
                .isEqualTo(booking);
        assertThat(failed.status()).isEqualTo(BookingStatus.FAILED);
        assertThat(failed.paymentId()).isEqualTo(payment);
        assertThat(booking.paymentId()).isNull();
        notPayable(confirmed, NOW, BookingStatus.CONFIRMED);
        notPayable(failed, NOW, BookingStatus.FAILED);
    }

    /** Sürüm (ADR-0082): açılınca 1, her durum değişikliğinde bir artar; ret sonrası yeniden açılış da yeni sürüm. */
    @Test
    void everyStatusChangeIsANewVersion() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));
        UUID payment = UUID.randomUUID();

        Booking paying = booking.paying();
        Booking reopened = paying.paymentFailed("card-declined");
        Booking confirmed = reopened.paying().confirmed(payment);

        assertThat(booking.version()).isEqualTo(Booking.FIRST_VERSION).isEqualTo(1);
        assertThat(paying.version()).isEqualTo(2);
        assertThat(reopened.version()).isEqualTo(3);
        assertThat(reopened.status()).isEqualTo(booking.status());
        assertThat(confirmed.version()).isEqualTo(5);
        assertThat(booking.expired().version()).isEqualTo(2);
        assertThat(booking.paying().failed(payment).version()).isEqualTo(3);
    }

    /** İçerik (ADR-0099) teklifle gelir ve her durum değişikliğinde kalır. */
    @Test
    void theItemsOfTheQuoteAreKeptThroughEveryChange() {
        HeldItems items = new HeldItems.Slots(List.of(new HeldItems.SlotPosition("A", "1", 3)));

        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES, items));

        assertThat(booking.items()).isEqualTo(items);
        assertThat(booking.paying().confirmed(UUID.randomUUID()).items()).isEqualTo(items);
    }

    @Test
    void aVersionStartsAtOne() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));

        assertThatThrownBy(() -> new Booking(
                        booking.id(),
                        CUSTOMER,
                        PROVIDER,
                        HOLD,
                        PRICE,
                        BookingStatus.PENDING_PAYMENT,
                        EXPIRES,
                        booking.createdAt(),
                        null,
                        Contact.NONE,
                        null,
                        null,
                        0,
                        null))
                .isInstanceOf(SystemException.class);
    }

    /** İptal (ADR-0094): yalnızca onaylı rezervasyon; nedeni taşır, ödemesi kalır; ret onaya döndürür ve nedeni siler. */
    @Test
    void aConfirmedBookingIsCancelledWithItsReasonAndKeepsItsPayment() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));
        UUID payment = UUID.randomUUID();
        Booking confirmed = booking.paying().confirmed(payment);

        Booking cancelling = confirmed.cancelling(CancellationReason.CUSTOMER);
        Booking cancelled = cancelling.cancelled();
        Booking kept = cancelling.kept();

        assertThat(cancelling.status()).isEqualTo(BookingStatus.CANCELLING);
        assertThat(cancelling.cancellation()).isEqualTo(CancellationReason.CUSTOMER);
        assertThat(cancelling.paymentId()).isEqualTo(payment);
        assertThat(cancelling.version()).isEqualTo(confirmed.version() + 1);
        assertThat(cancelled.status()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(cancelled.cancellation()).isEqualTo(CancellationReason.CUSTOMER);
        assertThat(cancelled.paymentId()).isEqualTo(payment);
        assertThat(cancelled.statusAt(EXPIRES.plusSeconds(1))).isEqualTo(BookingStatus.CANCELLED);
        assertThat(kept.status()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(kept.cancellation()).isNull();
        assertThat(kept.paymentId()).isEqualTo(payment);
        assertThat(kept).usingRecursiveComparison().ignoringFields("version").isEqualTo(confirmed);
        assertThat(confirmed.cancellation()).isNull();
        assertThat(booking.isOpen()).isTrue();
        assertThat(cancelling.isOpen()).isFalse();
    }

    /** Onaylı olmayan rezervasyon iptal edilmez: 409 ({@code BKG-BUS-0008}); iptali süren de. */
    @Test
    void onlyAConfirmedBookingIsCancellable() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));
        UUID payment = UUID.randomUUID();
        Booking confirmed = booking.paying().confirmed(payment);

        confirmed.requireCancellable();

        notCancellable(booking, BookingStatus.PENDING_PAYMENT);
        notCancellable(booking.paying(), BookingStatus.PAYING);
        notCancellable(booking.paying().failed(payment), BookingStatus.FAILED);
        notCancellable(booking.expired(), BookingStatus.EXPIRED);
        notCancellable(confirmed.cancelling(CancellationReason.EVENT_CANCELLED), BookingStatus.CANCELLING);
        notCancellable(confirmed.cancelling(CancellationReason.RESOURCE_CLOSED).cancelled(), BookingStatus.CANCELLED);
        assertThatThrownBy(booking::cancelled).isInstanceOf(SystemException.class);
        assertThatThrownBy(() -> booking.cancelling(CancellationReason.CUSTOMER))
                .isInstanceOf(SystemException.class);
    }

    private static void notCancellable(Booking booking, BookingStatus status) {
        assertThatThrownBy(booking::requireCancellable).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo("BKG-BUS-0008");
            assertThat(e.reason()).isEqualTo(BusinessException.Reason.CONFLICT);
            assertThat(e.args()).containsExactly(booking.id().value(), status);
        });
    }

    private static void notPayable(Booking booking, Instant at, BookingStatus status) {
        assertThatThrownBy(() -> booking.requirePayable(at)).isInstanceOfSatisfying(BusinessException.class, e -> {
            assertThat(e.code()).isEqualTo("BKG-BUS-0004");
            assertThat(e.reason()).isEqualTo(BusinessException.Reason.CONFLICT);
            assertThat(e.args()).containsExactly(booking.id().value(), status);
        });
    }

    @Test
    void anIdReadsAsItsUuid() {
        BookingId id = BookingId.newId(NOW.toEpochMilli());

        assertThat(id).hasToString(id.value().toString());
        assertThat(UuidV7.epochMillis(id.value())).isEqualTo(NOW.toEpochMilli());
    }

    @Test
    void theSameRequestIsTheSameCustomerAndAddress() {
        Booking booking = open(new HoldQuote(HOLD.holdId(), CUSTOMER, PROVIDER, PRICE, EXPIRES));

        assertThat(booking.isTheSameRequest(CUSTOMER, HOLD)).isTrue();
        assertThat(booking.isTheSameRequest(UUID.randomUUID(), HOLD)).isFalse();
        assertThat(booking.isTheSameRequest(CUSTOMER, new HoldRef.Slot(UUID.randomUUID(), HOLD.holdId())))
                .isFalse();
    }

    private static Booking open(HoldQuote quote) {
        return Booking.open(BookingId.newId(NOW.toEpochMilli()), CUSTOMER, Contact.NONE, HOLD, quote, NOW);
    }

    private static void notFound(HoldQuote quote) {
        assertThatThrownBy(() -> open(quote))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        failed -> assertThat(failed.code()).isEqualTo("BKG-BUS-0001"));
    }
}
