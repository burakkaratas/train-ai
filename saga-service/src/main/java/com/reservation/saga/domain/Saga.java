package com.reservation.saga.domain;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import com.reservation.saga.domain.Command.CancelBooking;
import com.reservation.saga.domain.Command.Charge;
import com.reservation.saga.domain.Command.ConfirmBooking;
import com.reservation.saga.domain.Command.ConfirmSale;
import com.reservation.saga.domain.Command.FailBooking;
import com.reservation.saga.domain.Command.KeepBooking;
import com.reservation.saga.domain.Command.Refund;
import com.reservation.saga.domain.Command.ReleaseSale;
import com.reservation.saga.domain.Command.ReopenBooking;
import com.reservation.saga.domain.Reply.Captured;
import com.reservation.saga.domain.Reply.Declined;
import com.reservation.saga.domain.Reply.PaymentFailed;
import com.reservation.saga.domain.Reply.Refunded;
import com.reservation.saga.domain.Reply.Rejected;
import com.reservation.saga.domain.Reply.ReleaseRejected;
import com.reservation.saga.domain.Reply.Released;
import com.reservation.saga.domain.Reply.Sold;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * Bir ödemenin ya da iptalin saga'sı (ADR-0076, ADR-0094). Ödeme saga'sı rezervasyonun ödeme isteğiyle açılır, payment'ın
 * ve inventory'nin yanıtlarıyla ilerler, booking'e sonucu söyleyerek biter. İptal saga'sı iptal isteğiyle açılır:
 * inventory satışı geri alır, payment parayı iade eder, booking'e söylenir; inventory reddederse rezervasyon onaylı
 * kalır.
 *
 * <p>Geçiş saf: {@link #on} yanıtı şimdiki adımla karşılaştırır, tutuyorsa yeni hali ve gönderilecek komutu döner.
 * Beklenmeyen yanıt (tekrar gelen, geç gelen, başka bir ödemenin) boş döner, saga değişmez. Bu yüzden en az bir kez
 * teslim zararsız.
 *
 * @param paymentId ödemenin kimliği: ödeme saga'sında para alındıktan sonra, iptal saga'sında baştan (iade edilecek
 *     ödeme); satış, geri alma ve iade bununla eşleşir
 * @param failure para alınamadıysa nedeni (booking'e gider); iptal reddedildiyse inventory'nin kodu
 * @param cancellation iptal saga'sında iptalin nedeni (inventory'ye gider); ödeme saga'sında yok
 * @param attempts şimdiki adımın komutunun kaç kez yeniden gönderildiği
 * @param deadline şimdiki adımın son tarihi; geçerse komut yeniden gönderilir. Bitmiş saga'da yok.
 * @param version her değişiklikte bir artar; güncelleme koşullu (iki pod aynı yanıtı işlerse biri yazar)
 */
public record Saga(
        UUID id,
        BookingSnapshot booking,
        SagaStatus status,
        @Nullable UUID paymentId,
        @Nullable String failure,
        @Nullable String cancellation,
        int attempts,
        @Nullable Instant deadline,
        int version,
        Instant createdAt,
        Instant updatedAt) {

    /** Sağlayıcıya ulaşılamadığında booking'e giden neden (ADR-0074 ile aynı). */
    public static final String PROVIDER_UNREACHABLE = "provider-unreachable";

    /** En uzun bekleme: yeniden gönderimin aralığı her denemede iki katına çıkar, bundan uzun olmaz. */
    public static final Duration MAX_BACKOFF = Duration.ofMinutes(5);

    /** Ödeme isteği geldi: saga {@code CHARGING}'de açılır, payment'a CHARGE gider. */
    public static Transition start(UUID id, BookingSnapshot booking, Instant now, Duration timeout) {
        Saga saga = new Saga(id, booking, SagaStatus.CHARGING, null, null, null, 0, now.plus(timeout), 0, now, now);
        return new Transition(saga, new Charge(booking));
    }

    /**
     * İptal isteği geldi (ADR-0094): saga {@code RELEASING_SALE}'de açılır, inventory'ye RELEASE_SALE gider; iade
     * edilecek ödeme baştan bellidir.
     */
    public static Transition startCancellation(
            UUID id, BookingSnapshot booking, UUID paymentId, String reason, Instant now, Duration timeout) {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(reason, "reason");
        Saga saga = new Saga(
                id, booking, SagaStatus.RELEASING_SALE, paymentId, null, reason, 0, now.plus(timeout), 0, now, now);
        return new Transition(saga, new ReleaseSale(booking, paymentId, reason));
    }

    /** Yanıtın geçişi; yanıt şimdiki adımın beklediği değilse boş. */
    public Optional<Transition> on(Reply reply, Instant now, Duration timeout) {
        return switch (status) {
            case CHARGING -> charged(reply, now, timeout);
            case CONFIRMING_SALE -> sold(reply, now, timeout);
            case REFUNDING -> refunded(reply, now, SagaStatus.FAILED, FailBooking::new);
            case RELEASING_SALE -> released(reply, now, timeout);
            case REFUNDING_CANCELLATION -> refunded(reply, now, SagaStatus.CANCELLED, CancelBooking::new);
            case CONFIRMED, PAYMENT_FAILED, FAILED, CANCELLED, CANCEL_REJECTED -> Optional.empty();
        };
    }

    private Optional<Transition> charged(Reply reply, Instant now, Duration timeout) {
        return switch (reply) {
            case Captured(UUID payment) ->
                Optional.of(step(SagaStatus.CONFIRMING_SALE, payment, now, timeout, new ConfirmSale(booking, payment)));
            case Declined(String reason) -> Optional.of(paymentFailed(reason, now));
            case PaymentFailed() -> Optional.of(paymentFailed(PROVIDER_UNREACHABLE, now));
            case Refunded _, Sold _, Rejected _, Released _, ReleaseRejected _ -> Optional.empty();
        };
    }

    private Optional<Transition> sold(Reply reply, Instant now, Duration timeout) {
        return switch (reply) {
            case Sold(UUID payment)
            when payment.equals(paymentId) ->
                Optional.of(ended(SagaStatus.CONFIRMED, null, now, new ConfirmBooking(payment)));
            case Rejected(UUID payment)
            when payment.equals(paymentId) ->
                Optional.of(step(SagaStatus.REFUNDING, payment, now, timeout, new Refund(payment)));
            default -> Optional.empty();
        };
    }

    private Optional<Transition> released(Reply reply, Instant now, Duration timeout) {
        return switch (reply) {
            case Released(UUID payment)
            when payment.equals(paymentId) ->
                Optional.of(step(SagaStatus.REFUNDING_CANCELLATION, payment, now, timeout, new Refund(payment)));
            case ReleaseRejected(UUID payment, String rejection)
            when payment.equals(paymentId) ->
                Optional.of(ended(SagaStatus.CANCEL_REJECTED, rejection, now, new KeepBooking(rejection)));
            default -> Optional.empty();
        };
    }

    /** İade geldi: ödeme saga'sı {@code FAILED}, iptal saga'sı {@code CANCELLED}; booking'e ödemesiyle söylenir. */
    private Optional<Transition> refunded(Reply reply, Instant now, SagaStatus end, Function<UUID, Command> command) {
        return switch (reply) {
            case Refunded(UUID payment)
            when payment.equals(paymentId) -> Optional.of(ended(end, null, now, command.apply(payment)));
            default -> Optional.empty();
        };
    }

    private Transition paymentFailed(String reason, Instant now) {
        return ended(SagaStatus.PAYMENT_FAILED, reason, now, new ReopenBooking(reason));
    }

    private Transition step(SagaStatus next, UUID payment, Instant now, Duration timeout, Command command) {
        Saga saga = new Saga(
                id, booking, next, payment, failure, cancellation, 0, now.plus(timeout), version + 1, createdAt, now);
        return new Transition(saga, command);
    }

    private Transition ended(SagaStatus next, @Nullable String reason, Instant now, Command command) {
        Saga saga = new Saga(
                id, booking, next, paymentId, reason, cancellation, attempts, null, version + 1, createdAt, now);
        return new Transition(saga, command);
    }

    /**
     * Son tarih geçti: şimdiki adımın komutu yeniden gönderilir, son tarih ileri alınır. Bekleme her denemede iki katına
     * çıkar ({@code timeout}, 2×, 4×...), en çok {@link #MAX_BACKOFF}. Bitmiş saga'da boş.
     */
    public Optional<Transition> retried(Instant now, Duration timeout) {
        if (!status.isActive()) {
            return Optional.empty();
        }
        int next = attempts + 1;
        Duration wait = timeout.multipliedBy(1L << Math.min(next, 16));
        Instant due = now.plus(Collections.min(List.of(wait, MAX_BACKOFF)));
        Saga saga =
                new Saga(id, booking, status, paymentId, failure, cancellation, next, due, version + 1, createdAt, now);
        return Optional.of(new Transition(saga, pendingCommand()));
    }

    private Command pendingCommand() {
        return switch (status) {
            case CHARGING -> new Charge(booking);
            case CONFIRMING_SALE -> new ConfirmSale(booking, Objects.requireNonNull(paymentId));
            case REFUNDING, REFUNDING_CANCELLATION -> new Refund(Objects.requireNonNull(paymentId));
            case RELEASING_SALE ->
                new ReleaseSale(booking, Objects.requireNonNull(paymentId), Objects.requireNonNull(cancellation));
            // retried() bitmiş saga'yı buraya getirmez.
            case CONFIRMED, PAYMENT_FAILED, FAILED, CANCELLED, CANCEL_REJECTED ->
                throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
    }
}
