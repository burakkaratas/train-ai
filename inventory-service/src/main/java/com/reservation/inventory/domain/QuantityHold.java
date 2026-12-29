package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Ayakta bir bölümün havuzundan birkaç yerin birkaç dakikalığına tutulması (ADR-0040). Yerler eşdeğerdir, numarası
 * yoktur: tutma "bu bölümden 4 yer" der. Hepsi ya da hiçbiri: havuzda {@code quantity} kadar boş yer yoksa tutma olmaz.
 *
 * <p>{@link SlotHold} gibi geçicidir: süresi dolunca kendiliğinden kalkar. Kalıcı durum (satış) step-05'te.
 *
 * @param holderId tutan kullanıcı (token'daki {@code sub}); yalnızca o (ve yönetici) bırakabilir
 * @param quantity kaç yer, 1 ile {@value #MAX_QUANTITY} arası
 * @param price tutma anındaki tutar, üyeliğin indirimiyle (ADR-0105); teklif ve satış bunu kullanır. {@code null}: fiyat
 *     saklamayan eski sürümün yazdığı tutma, bugünkü liste fiyatı hesaplanır
 */
public record QuantityHold(
        HoldId id,
        EventId eventId,
        SectionCode section,
        UUID holderId,
        int quantity,
        Instant expiresAt,
        @Nullable Money price) {

    /** Fiyatı henüz konmamış tutma. */
    public QuantityHold(
            HoldId id, EventId eventId, SectionCode section, UUID holderId, int quantity, Instant expiresAt) {
        this(id, eventId, section, holderId, quantity, expiresAt, null);
    }

    /** Bir tutmada en çok bu kadar yer; slot tutmasıyla aynı sınır ({@link SlotHold#MAX_SLOTS}). */
    public static final int MAX_QUANTITY = SlotHold.MAX_SLOTS;

    public QuantityHold {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(section, "section");
        Objects.requireNonNull(holderId, "holderId");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (quantity < 1 || quantity > MAX_QUANTITY) {
            throw new ValidationException("INV-VAL-0032", quantity, MAX_QUANTITY);
        }
    }

    /**
     * Yeni bir tutma: tutan isteği yapan kullanıcı, süresi şimdiden {@code ttl} sonra, milisaniyeye kesilmiş (Redis
     * milisaniye saklar). Etkinliğin tutmaya açık olduğu ({@link Event#requireHoldable}) ayrıca denetlenir.
     */
    public static QuantityHold place(
            HoldId id, Event event, SectionCode section, Requester requester, int quantity, Instant now, Duration ttl) {
        return new QuantityHold(
                id,
                event.id(),
                section,
                requester.userId(),
                quantity,
                now.plus(ttl).truncatedTo(ChronoUnit.MILLIS));
    }

    /** Aynı tutma, sabitlenen tutarla. */
    public QuantityHold at(Money fixed) {
        return new QuantityHold(id, eventId, section, holderId, quantity, expiresAt, fixed);
    }

    /** Bu kullanıcı tutmayı bırakabilir mi? Tutan ya da yönetici. */
    public boolean isReleasableBy(Requester requester) {
        return requester.admin() || holderId.equals(requester.userId());
    }
}
