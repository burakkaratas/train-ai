package com.reservation.booking.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingStatus;
import com.reservation.booking.domain.CancellationReason;
import com.reservation.booking.domain.HeldItems;
import com.reservation.booking.domain.HoldKind;
import com.reservation.booking.domain.HoldRef;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Bir rezervasyon. Müşterinin kimliği yazılmaz: istemci zaten kendisi. Tutmanın adresi ayırma türüne göre değişir
 * ({@code kind}, ADR-0071); türe ait olmayan alan yanıtta yoktur.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "kind")
@JsonSubTypes({
    @JsonSubTypes.Type(value = BookingResponse.SlotBookingResponse.class, name = "SLOT"),
    @JsonSubTypes.Type(value = BookingResponse.QuantityBookingResponse.class, name = "QUANTITY"),
    @JsonSubTypes.Type(value = BookingResponse.RangeBookingResponse.class, name = "RANGE")
})
@JsonPropertyOrder({"id", "providerId", "kind", "holdId", "eventId", "section", "resourceId"})
@Schema(
        description = "Bir rezervasyon: tutmanın adresi ayırma türüne göre",
        oneOf = {
            BookingResponse.SlotBookingResponse.class,
            BookingResponse.QuantityBookingResponse.class,
            BookingResponse.RangeBookingResponse.class
        },
        discriminatorProperty = "kind",
        discriminatorMapping = {
            @DiscriminatorMapping(value = "SLOT", schema = BookingResponse.SlotBookingResponse.class),
            @DiscriminatorMapping(value = "QUANTITY", schema = BookingResponse.QuantityBookingResponse.class),
            @DiscriminatorMapping(value = "RANGE", schema = BookingResponse.RangeBookingResponse.class)
        })
sealed interface BookingResponse {

    String PROVIDER = "Satan sağlayıcı (ADR-0057): slot ve adette etkinliğin sağlayıcısı, aralıkta kaynağın sahibi."
            + " step-05.15'ten önce açılmış rezervasyonda doldurulana kadar yok.";
    String PAYMENT = "payment-service'teki ödeme: CONFIRMED, FAILED, CANCELLING ve CANCELLED rezervasyonlarda; iptalde"
            + " iade edilen ödeme";
    String CANCELLATION = "İptalin nedeni (ADR-0094): CUSTOMER (müşteri), EVENT_CANCELLED (sağlayıcı etkinliği iptal"
            + " etti), RESOURCE_CLOSED (sağlayıcı kaynağı kapattı). Yalnızca CANCELLING ve CANCELLED rezervasyonda";
    String PAYMENT_FAILURE =
            "Son ödeme denemesi neden alınamadı (ADR-0074): sağlayıcının ret nedeni (ör. INSUFFICIENT_FUNDS) ya da"
                    + " provider-unreachable. Yalnızca PENDING_PAYMENT rezervasyonda; yeni bir yöntemle ve yeni bir anahtarla"
                    + " yeniden ödenir";

    String ITEMS = "step-17.4'ten önce açılmış rezervasyonda yok (ADR-0099)";
    String SLOTS = "Rezerve edilen yerler. " + ITEMS;
    String QUANTITY = "Rezerve edilen adet. " + ITEMS;

    UUID id();

    @JsonProperty("kind")
    HoldKind kind();

    /** Domain'den, elle (ADR-0071): tutmanın türü kaydı seçer. */
    static BookingResponse from(Booking booking, Instant now) {
        UUID id = booking.id().value();
        PriceResponse price = PriceResponse.from(booking.price());
        BookingStatus status = booking.statusAt(now);
        return switch (booking.hold()) {
            case HoldRef.Slot slot ->
                new SlotBookingResponse(
                        id,
                        booking.providerId(),
                        slot.holdId(),
                        slot.eventId(),
                        price,
                        status,
                        booking.expiresAt(),
                        booking.createdAt(),
                        booking.paymentId(),
                        booking.paymentFailure(),
                        booking.cancellation(),
                        booking.items() instanceof HeldItems.Slots held ? SlotPositionResponse.from(held) : null);
            case HoldRef.Quantity quantity ->
                new QuantityBookingResponse(
                        id,
                        booking.providerId(),
                        quantity.holdId(),
                        quantity.eventId(),
                        quantity.section(),
                        price,
                        status,
                        booking.expiresAt(),
                        booking.createdAt(),
                        booking.paymentId(),
                        booking.paymentFailure(),
                        booking.cancellation(),
                        booking.items() instanceof HeldItems.Quantity held ? held.quantity() : null);
            case HoldRef.Range range ->
                new RangeBookingResponse(
                        id,
                        booking.providerId(),
                        range.holdId(),
                        range.resourceId(),
                        price,
                        status,
                        booking.expiresAt(),
                        booking.createdAt(),
                        booking.paymentId(),
                        booking.paymentFailure(),
                        booking.cancellation(),
                        booking.items() instanceof HeldItems.Range held ? held.from() : null,
                        booking.items() instanceof HeldItems.Range held ? held.to() : null);
        };
    }

    /** Bir yer: bölüm, sıra, numara. */
    record SlotPositionResponse(
            @Schema(example = "A") String section,
            @Schema(example = "1") String row,
            @Schema(example = "3") int number) {

        static List<SlotPositionResponse> from(HeldItems.Slots held) {
            return held.positions().stream()
                    .map(slot -> new SlotPositionResponse(slot.section(), slot.row(), slot.number()))
                    .toList();
        }
    }

    @Schema(description = "Slot tutmasının rezervasyonu")
    record SlotBookingResponse(
            UUID id,
            @Schema(description = PROVIDER) @Nullable UUID providerId,
            UUID holdId,
            UUID eventId,
            PriceResponse price,
            BookingStatus status,
            Instant expiresAt,
            Instant createdAt,
            @Schema(description = PAYMENT) @Nullable UUID paymentId,
            @Schema(description = PAYMENT_FAILURE) @Nullable String paymentFailure,
            @Schema(description = CANCELLATION) @Nullable CancellationReason cancellationReason,
            @Schema(description = SLOTS) @Nullable List<SlotPositionResponse> slots)
            implements BookingResponse {

        @Override
        @Schema(allowableValues = "SLOT", requiredMode = Schema.RequiredMode.REQUIRED)
        public HoldKind kind() {
            return HoldKind.SLOT;
        }
    }

    @Schema(description = "Adet tutmasının rezervasyonu")
    record QuantityBookingResponse(
            UUID id,
            @Schema(description = PROVIDER) @Nullable UUID providerId,
            UUID holdId,
            UUID eventId,
            String section,
            PriceResponse price,
            BookingStatus status,
            Instant expiresAt,
            Instant createdAt,
            @Schema(description = PAYMENT) @Nullable UUID paymentId,
            @Schema(description = PAYMENT_FAILURE) @Nullable String paymentFailure,
            @Schema(description = CANCELLATION) @Nullable CancellationReason cancellationReason,

            @Schema(description = QUANTITY, example = "3") @Nullable
            Integer quantity)
            implements BookingResponse {

        @Override
        @Schema(allowableValues = "QUANTITY", requiredMode = Schema.RequiredMode.REQUIRED)
        public HoldKind kind() {
            return HoldKind.QUANTITY;
        }
    }

    @Schema(description = "Aralık tutmasının rezervasyonu")
    record RangeBookingResponse(
            UUID id,
            @Schema(description = PROVIDER) @Nullable UUID providerId,
            UUID holdId,
            UUID resourceId,
            PriceResponse price,
            BookingStatus status,
            Instant expiresAt,
            Instant createdAt,
            @Schema(description = PAYMENT) @Nullable UUID paymentId,
            @Schema(description = PAYMENT_FAILURE) @Nullable String paymentFailure,
            @Schema(description = CANCELLATION) @Nullable CancellationReason cancellationReason,

            @Schema(description = "Aralığın başı. " + ITEMS) @Nullable
            Instant from,

            @Schema(description = "Aralığın sonu (hariç). " + ITEMS) @Nullable
            Instant to)
            implements BookingResponse {

        @Override
        @Schema(allowableValues = "RANGE", requiredMode = Schema.RequiredMode.REQUIRED)
        public HoldKind kind() {
            return HoldKind.RANGE;
        }
    }
}
