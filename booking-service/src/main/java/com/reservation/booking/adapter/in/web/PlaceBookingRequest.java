package com.reservation.booking.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.reservation.booking.domain.HoldKind;
import com.reservation.booking.domain.HoldRef;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Rezervasyon isteği (ADR-0046): müşteri önce inventory'de tutar, sonra tutmanın adresiyle buraya gelir. Adres
 * ayırma türüne göre değişir; {@code kind} hangi kaydın okunacağını seçer (ADR-0071): slot için {@code eventId}, adet
 * için {@code eventId} ve {@code section}, aralık için {@code resourceId}. Eksik alan doğrulamada düşer
 * ({@code PLT-VAL-0001}), bilinmeyen ya da eksik {@code kind} okunamaz ({@code PLT-VAL-0002}), türe ait olmayan alan
 * yok sayılır (platformun JSON politikası: alan esnek).
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "kind")
@JsonSubTypes({
    @JsonSubTypes.Type(value = PlaceBookingRequest.PlaceSlotBookingRequest.class, name = "SLOT"),
    @JsonSubTypes.Type(value = PlaceBookingRequest.PlaceQuantityBookingRequest.class, name = "QUANTITY"),
    @JsonSubTypes.Type(value = PlaceBookingRequest.PlaceRangeBookingRequest.class, name = "RANGE")
})
@Schema(
        description = "Rezervasyon isteği: tutmanın adresi ayırma türüne göre",
        oneOf = {
            PlaceBookingRequest.PlaceSlotBookingRequest.class,
            PlaceBookingRequest.PlaceQuantityBookingRequest.class,
            PlaceBookingRequest.PlaceRangeBookingRequest.class
        },
        discriminatorProperty = "kind",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "SLOT", schema = PlaceBookingRequest.PlaceSlotBookingRequest.class),
            @DiscriminatorMapping(value = "QUANTITY", schema = PlaceBookingRequest.PlaceQuantityBookingRequest.class),
            @DiscriminatorMapping(value = "RANGE", schema = PlaceBookingRequest.PlaceRangeBookingRequest.class)
        })
sealed interface PlaceBookingRequest {

    /** Ayırıcı: JSON'daki {@code kind}; okunurken kaydı seçer, kayıtta alan olarak tutulmaz. */
    @JsonProperty("kind")
    HoldKind kind();

    /** Domain'in adresi; eşleme burada, elle (ADR-0071). */
    HoldRef hold();

    /** Etkinliğin numaralı slotlarındaki tutma. */
    @Schema(description = "Slot tutmasının rezervasyonu")
    record PlaceSlotBookingRequest(
            @Schema(description = "Etkinlik") @NotNull UUID eventId,

            @Schema(description = "inventory'deki tutmanın kimliği") @NotNull
            UUID holdId)
            implements PlaceBookingRequest {

        @Override
        @Schema(description = "Ayırma türü", allowableValues = "SLOT", requiredMode = Schema.RequiredMode.REQUIRED)
        public HoldKind kind() {
            return HoldKind.SLOT;
        }

        @Override
        public HoldRef hold() {
            return new HoldRef.Slot(eventId, holdId);
        }
    }

    /** Etkinliğin ayakta bölümündeki adet tutması. */
    @Schema(description = "Adet tutmasının rezervasyonu")
    record PlaceQuantityBookingRequest(
            @Schema(description = "Etkinlik") @NotNull UUID eventId,

            @Schema(description = "Ayakta bölümün kodu", example = "SAHA") @NotNull
            String section,

            @Schema(description = "inventory'deki tutmanın kimliği") @NotNull
            UUID holdId)
            implements PlaceBookingRequest {

        @Override
        @Schema(description = "Ayırma türü", allowableValues = "QUANTITY", requiredMode = Schema.RequiredMode.REQUIRED)
        public HoldKind kind() {
            return HoldKind.QUANTITY;
        }

        @Override
        public HoldRef hold() {
            return new HoldRef.Quantity(eventId, section, holdId);
        }
    }

    /** Kaynaktaki zaman aralığı tutması. */
    @Schema(description = "Aralık tutmasının rezervasyonu")
    record PlaceRangeBookingRequest(
            @Schema(description = "Kaynak") @NotNull UUID resourceId,

            @Schema(description = "inventory'deki tutmanın kimliği") @NotNull
            UUID holdId)
            implements PlaceBookingRequest {

        @Override
        @Schema(description = "Ayırma türü", allowableValues = "RANGE", requiredMode = Schema.RequiredMode.REQUIRED)
        public HoldKind kind() {
            return HoldKind.RANGE;
        }

        @Override
        public HoldRef hold() {
            return new HoldRef.Range(resourceId, holdId);
        }
    }
}
