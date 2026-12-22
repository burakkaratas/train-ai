package com.reservation.inventory.adapter.in.messaging;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.inventory.application.port.in.BookingSales;
import com.reservation.inventory.domain.BookingAllocation;
import com.reservation.inventory.domain.BookingAllocation.Target;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.UUID;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * {@code booking.events}'in dinleyicisi (ADR-0074): rezervasyon açılınca ({@code CREATED}) ve ödemesi istenince
 * ({@code PAYMENT_REQUESTED}) ayırması saklanır; para alınınca satış onunla yapılır. İkisi de aynı ayırmayı taşır:
 * biri kaybolsa öbürü yeter. Öbür türler (ve tanınmayan {@code UNKNOWN}) atlanır.
 */
@Component
class BookingEventListener {

    static final String TOPIC = "booking.events";

    private final BookingSales sales;

    BookingEventListener(BookingSales sales) {
        this.sales = sales;
    }

    @KafkaListener(topics = TOPIC)
    void on(BookingEvent event) {
        switch (event.getType()) {
            case CREATED, PAYMENT_REQUESTED -> sales.allocated(allocation(event));
            case CONFIRMED, FAILED, EXPIRED, UNKNOWN -> {
                // Satışın sonucu ya da düşen rezervasyon: inventory'nin işi yok (tutma kendi süresiyle kalkar).
            }
        }
    }

    static BookingAllocation allocation(BookingEvent event) {
        UUID booking = UUID.fromString(event.getBookingId());
        UUID holder = UUID.fromString(event.getCustomerId());
        return switch (event.getAllocation()) {
            case SlotAllocation slot ->
                new BookingAllocation(
                        booking, holder, hold(slot.getHoldId()), new Target.Slot(new EventId(uuid(slot.getEventId()))));
            case QuantityAllocation quantity ->
                new BookingAllocation(
                        booking,
                        holder,
                        hold(quantity.getHoldId()),
                        new Target.Quantity(
                                new EventId(uuid(quantity.getEventId())), new SectionCode(quantity.getSection())));
            case RangeAllocation range ->
                new BookingAllocation(
                        booking,
                        holder,
                        hold(range.getHoldId()),
                        new Target.Range(new ResourceId(uuid(range.getResourceId()))));
            // Üretilen sınıflar dışında bir nesne gelemez (deserializer şemanın birleşimini okur).
            default -> throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
        };
    }

    private static HoldId hold(String value) {
        return new HoldId(uuid(value));
    }

    private static UUID uuid(String value) {
        return UUID.fromString(value);
    }
}
