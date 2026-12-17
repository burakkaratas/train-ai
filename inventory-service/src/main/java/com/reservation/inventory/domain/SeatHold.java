package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Bir etkinliğin birkaç koltuğunun birkaç dakikalığına tutulması (ADR-0032). Hepsi ya da hiçbiri: koltuklardan biri
 * tutulmuşsa ya da satılmışsa tutma olmaz.
 *
 * <p>Tutma geçicidir: süresi dolunca kendiliğinden kalkar, kimsenin silmesi gerekmez. Kalıcı durum (satış) step-05'te.
 *
 * @param holderId tutan kullanıcı (token'daki {@code sub}); yalnızca o (ve yönetici) bırakabilir
 * @param seats verildiği sırayla, tekrarsız
 */
public record SeatHold(HoldId id, EventId eventId, UUID holderId, List<SeatId> seats, Instant expiresAt) {

    /** Bir tutmada en çok bu kadar koltuk. Bir kişi bir kaynağı tek istekle tutamasın. */
    public static final int MAX_SEATS = 10;

    public SeatHold {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(expiresAt, "expiresAt");
        seats = List.copyOf(seats);
        if (seats.isEmpty() || seats.size() > MAX_SEATS) {
            throw new ValidationException("INV-VAL-0021", seats.size(), MAX_SEATS);
        }
        Set<SeatId> seen = new HashSet<>();
        for (SeatId seat : seats) {
            if (!seen.add(seat)) {
                throw new ValidationException("INV-VAL-0022", seat);
            }
        }
    }

    /**
     * Yeni bir tutma: tutan isteği yapan kullanıcı, süresi şimdiden {@code ttl} sonra, milisaniyeye kesilmiş (Redis
     * milisaniye saklar; yanıttaki, Redis'teki ve tablodaki bitiş aynı an olsun). Etkinliğin tutmaya açık olduğu
     * ({@link Event#requireHoldable}) ayrıca denetlenir.
     */
    public static SeatHold place(
            HoldId id, Event event, Requester requester, List<SeatId> seats, Instant now, Duration ttl) {
        return new SeatHold(
                id, event.id(), requester.userId(), seats, now.plus(ttl).truncatedTo(ChronoUnit.MILLIS));
    }

    /** Bu kullanıcı tutmayı bırakabilir mi? Tutan ya da yönetici. */
    public boolean isReleasableBy(Requester requester) {
        return requester.admin() || holderId.equals(requester.userId());
    }
}
