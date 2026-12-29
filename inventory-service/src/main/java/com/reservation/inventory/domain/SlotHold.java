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
import org.jspecify.annotations.Nullable;

/**
 * Bir etkinliğin birkaç slotunun birkaç dakikalığına tutulması (ADR-0032). Hepsi ya da hiçbiri: slotlardan biri
 * tutulmuşsa ya da satılmışsa tutma olmaz.
 *
 * <p>Tutma geçicidir: süresi dolunca kendiliğinden kalkar, kimsenin silmesi gerekmez. Kalıcı durum (satış) step-05'te.
 *
 * @param holderId tutan kullanıcı (token'daki {@code sub}); yalnızca o (ve yönetici) bırakabilir
 * @param slots verildiği sırayla, tekrarsız
 * @param price tutma anındaki tutar, üyeliğin indirimiyle (ADR-0105); teklif ve satış bunu kullanır. {@code null}: fiyat
 *     saklamayan eski sürümün yazdığı tutma, bugünkü liste fiyatı hesaplanır
 */
public record SlotHold(
        HoldId id,
        EventId eventId,
        UUID holderId,
        List<SlotId> slots,
        Instant expiresAt,
        @Nullable Money price) {

    /** Fiyatı henüz konmamış tutma. */
    public SlotHold(HoldId id, EventId eventId, UUID holderId, List<SlotId> slots, Instant expiresAt) {
        this(id, eventId, holderId, slots, expiresAt, null);
    }

    /** Bir tutmada en çok bu kadar slot. Bir kişi bir kaynağı tek istekle tutamasın. */
    public static final int MAX_SLOTS = 10;

    public SlotHold {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(expiresAt, "expiresAt");
        slots = List.copyOf(slots);
        if (slots.isEmpty() || slots.size() > MAX_SLOTS) {
            throw new ValidationException("INV-VAL-0021", slots.size(), MAX_SLOTS);
        }
        Set<SlotId> seen = new HashSet<>();
        for (SlotId slot : slots) {
            if (!seen.add(slot)) {
                throw new ValidationException("INV-VAL-0022", slot);
            }
        }
    }

    /**
     * Yeni bir tutma: tutan isteği yapan kullanıcı, süresi şimdiden {@code ttl} sonra, milisaniyeye kesilmiş (Redis
     * milisaniye saklar; yanıttaki, Redis'teki ve tablodaki bitiş aynı an olsun). Etkinliğin tutmaya açık olduğu
     * ({@link Event#requireHoldable}) ayrıca denetlenir.
     */
    public static SlotHold place(
            HoldId id, Event event, Requester requester, List<SlotId> slots, Instant now, Duration ttl) {
        return new SlotHold(
                id, event.id(), requester.userId(), slots, now.plus(ttl).truncatedTo(ChronoUnit.MILLIS));
    }

    /** Aynı tutma, sabitlenen tutarla. */
    public SlotHold at(Money fixed) {
        return new SlotHold(id, eventId, holderId, slots, expiresAt, fixed);
    }

    /** Bu kullanıcı tutmayı bırakabilir mi? Tutan ya da yönetici. */
    public boolean isReleasableBy(Requester requester) {
        return requester.admin() || holderId.equals(requester.userId());
    }
}
