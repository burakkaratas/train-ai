package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.domain.EventSeat;
import com.reservation.inventory.domain.SeatId;
import com.reservation.inventory.domain.SeatStatus;
import com.reservation.inventory.domain.SectionCode;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * {@code event_seat} tablosunun bir satırı, yalnızca okumak için ({@code @Immutable}). Satırlar JPA ile değil, tek bir
 * {@code INSERT ... SELECT} ile yazılır ({@link EventSeatJpaRepository#createFor}); tutma da koşullu bir
 * {@code UPDATE} ile ({@link EventSeatJpaRepository#hold}). Durum değişikliği (satış) step-05'te.
 *
 * <p>Tutma sütunları ({@code hold_id}, {@code hold_owner}, {@code held_until}) yalnızca Redis kapalıyken dolar
 * (ADR-0032). Süresi dolan tutma silinmez: {@code held_until} okunurken {@code now} ile karşılaştırılır.
 */
@Entity
@Table(name = "event_seat")
@Immutable
// eventId, rowPosition ve holdId yalnızca JPQL sorgularında kullanılır; Java'da okunmaz.
@SuppressWarnings("UnusedVariable")
class EventSeatEntity {

    @Id
    private UUID id;

    private UUID eventId;
    private String section;
    private int rowPosition;
    private String rowLabel;
    private short number;

    @Enumerated(EnumType.STRING)
    private SeatStatus status;

    private @Nullable UUID holdId;
    private @Nullable UUID holdOwner;
    private @Nullable Instant heldUntil;

    @SuppressWarnings("NullAway.Init")
    protected EventSeatEntity() {}

    /** Durum {@code now} anına göre: tabloda süresi dolmamış tutması olan boş koltuk {@code HELD}. */
    EventSeat toDomain(Instant now) {
        SeatStatus current = status == SeatStatus.AVAILABLE && isHeldAt(now) ? SeatStatus.HELD : status;
        return new EventSeat(new SeatId(id), new SectionCode(section), rowLabel, number, current);
    }

    boolean isHeldAt(Instant now) {
        return heldUntil != null && heldUntil.isAfter(now);
    }

    SeatId seatId() {
        return new SeatId(id);
    }

    @Nullable
    UUID holdOwner() {
        return holdOwner;
    }

    @Nullable
    Instant heldUntil() {
        return heldUntil;
    }
}
