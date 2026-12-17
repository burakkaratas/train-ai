package com.ticketing.event.adapter.out.persistence;

import com.ticketing.event.domain.EventSeat;
import com.ticketing.event.domain.SeatId;
import com.ticketing.event.domain.SeatStatus;
import com.ticketing.event.domain.SectionCode;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * {@code event_seat} tablosunun bir satırı, yalnızca okumak için ({@code @Immutable}). Satırlar JPA ile değil, tek bir
 * {@code INSERT ... SELECT} ile yazılır ({@link EventSeatJpaRepository#createFor}). Durum değişikliği (satış) step-05'te.
 */
@Entity
@Table(name = "event_seat")
@Immutable
// eventId ve rowPosition yalnızca JPQL sorgusunda kullanılır; Java'da okunmaz.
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

    @SuppressWarnings("NullAway.Init")
    protected EventSeatEntity() {}

    EventSeat toDomain() {
        return new EventSeat(new SeatId(id), new SectionCode(section), rowLabel, number, status);
    }
}
