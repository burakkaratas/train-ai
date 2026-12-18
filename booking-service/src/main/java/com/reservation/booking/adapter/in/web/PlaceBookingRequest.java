package com.reservation.booking.adapter.in.web;

import com.reservation.booking.domain.HoldKind;
import com.reservation.booking.domain.HoldRef;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Rezervasyon isteği (ADR-0046): müşteri önce inventory'de tutar, sonra tutmanın adresiyle buraya gelir. Türün
 * gerektirdiği alanlar dolu, diğerleri boş: slot için {@code eventId}, adet için {@code eventId} ve {@code section},
 * aralık için {@code resourceId}.
 */
record PlaceBookingRequest(
        @Schema(description = "Ayırma türü") @NotNull HoldKind kind,

        @Schema(description = "inventory'deki tutmanın kimliği") @NotNull
        UUID holdId,

        @Schema(description = "Etkinlik: slot ve adet tutmalarında") @Nullable
        UUID eventId,

        @Schema(description = "Ayakta bölümün kodu: adet tutmalarında", example = "SAHA") @Nullable
        String section,

        @Schema(description = "Kaynak: aralık tutmalarında") @Nullable
        UUID resourceId) {

    HoldRef hold() {
        return HoldRef.of(kind, holdId, eventId, section, resourceId);
    }
}
