package com.reservation.reporting.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Rezervasyonun bir durum değişikliği, olaydan (ADR-0082): okuma modelinde son durumu ({@code booking_current}) ve
 * huninin satırını ({@code fact_booking_status_change}) yazar.
 *
 * @param state değişiklikten sonraki satır; {@code updatedAt} değişikliğin anı
 * @param version rezervasyonun sürümü: son durum en yüksek sürümdür, sıra dışı gelen eski olay yenisini ezemez. 0, alan
 *     eklenmeden önce yayınlanmış olay
 * @param messageId olayın kimliği; yalnızca iz için, tekilleştirme sürümle
 */
public record BookingChange(BookingRow state, long version, UUID messageId) {

    public BookingChange {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(messageId, "messageId");
    }

    /** Değişikliğin anı. */
    public Instant occurredAt() {
        return state.updatedAt();
    }
}
