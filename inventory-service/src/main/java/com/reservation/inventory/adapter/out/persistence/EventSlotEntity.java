package com.reservation.inventory.adapter.out.persistence;

import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotStatus;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

/**
 * {@code event_slot} tablosunun bir satırı, yalnızca okumak için ({@code @Immutable}). Satırlar JPA ile değil, tek bir
 * {@code INSERT ... SELECT} ile yazılır ({@link EventSlotJpaRepository#createFor}); tutma da koşullu bir
 * {@code UPDATE} ile ({@link EventSlotJpaRepository#hold}). Durum değişikliği (satış) step-05'te.
 *
 * <p>Tutma sütunları ({@code hold_id}, {@code hold_owner}, {@code held_until}) yalnızca Redis kapalıyken dolar
 * (ADR-0032). Süresi dolan tutma silinmez: {@code held_until} okunurken {@code now} ile karşılaştırılır.
 */
@Entity
@Table(name = "event_slot")
@Immutable
// eventId, rowPosition ve holdId yalnızca JPQL sorgularında kullanılır; Java'da okunmaz.
@SuppressWarnings("UnusedVariable")
class EventSlotEntity {

    @Id
    private UUID id;

    private UUID eventId;
    private String section;
    private int rowPosition;
    private String rowLabel;
    private short number;

    @Enumerated(EnumType.STRING)
    private SlotStatus status;

    private @Nullable UUID holdId;
    private @Nullable UUID holdOwner;
    private @Nullable Instant heldUntil;
    private @Nullable BigDecimal holdPriceAmount;
    private @Nullable String holdPriceCurrency;

    @SuppressWarnings("NullAway.Init")
    protected EventSlotEntity() {}

    /** Durum {@code now} anına göre: tabloda süresi dolmamış tutması olan boş slot {@code HELD}. */
    EventSlot toDomain(Instant now) {
        SlotStatus current = status == SlotStatus.AVAILABLE && isHeldAt(now) ? SlotStatus.HELD : status;
        return new EventSlot(new SlotId(id), new SectionCode(section), rowLabel, number, current);
    }

    boolean isHeldAt(Instant now) {
        return heldUntil != null && heldUntil.isAfter(now);
    }

    SlotId slotId() {
        return new SlotId(id);
    }

    /** Tutma anında sabitlenen toplam; eski sürümün yazdığı tutmada yok. */
    @Nullable
    Money holdPrice() {
        return holdPriceAmount == null || holdPriceCurrency == null
                ? null
                : Money.of(holdPriceAmount, holdPriceCurrency);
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
