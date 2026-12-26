package com.reservation.reporting.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.QuantityAllocation;
import com.reservation.events.booking.RangeAllocation;
import com.reservation.events.booking.Recipient;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.platform.error.SystemException;
import com.reservation.reporting.domain.AllocationKind;
import com.reservation.reporting.domain.BookingChange;
import com.reservation.reporting.domain.BookingStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** booking olayından değişikliğe (ADR-0082): tür durum olur, açılış anı kimlikten, alıcı okunmaz. */
class BookingEventMapperTest {

    /** UUIDv7, ilk 48 biti 2026-12-21T10:00:00Z'nin milisaniyesi. */
    static final UUID BOOKING = UUID.fromString("01a2980b-3100-7000-8000-0000000000b1");

    static final Instant OPENED = Instant.parse("2026-12-21T10:00:00Z");
    static final UUID PROVIDER = UUID.fromString("0193f0a0-0000-7000-8000-0000000000a1");
    static final UUID EVENT = UUID.fromString("0193f0a0-0000-7000-8000-0000000000c1");
    static final UUID RESOURCE = UUID.fromString("0193f0a0-0000-7000-8000-0000000000f1");
    static final UUID HOLD = UUID.fromString("0193f0a0-0000-7000-8000-0000000000d1");
    static final UUID MESSAGE = UUID.fromString("0193f0a0-0000-7000-8000-0000000000e1");

    @Test
    void theEventBecomesTheBookingsLatestState() {
        BookingChange change = BookingEventMapper.change(
                event(BookingEventType.CONFIRMED, new SlotAllocation(EVENT.toString(), HOLD.toString()), 3));

        assertThat(change).isNotNull();
        assertThat(change.version()).isEqualTo(3);
        assertThat(change.messageId()).isEqualTo(MESSAGE);
        assertThat(change.occurredAt()).isEqualTo(OPENED.plusSeconds(90));
        assertThat(change.state()).satisfies(row -> {
            assertThat(row.bookingId()).isEqualTo(BOOKING);
            assertThat(row.providerId()).isEqualTo(PROVIDER);
            assertThat(row.status()).isEqualTo(BookingStatus.CONFIRMED);
            assertThat(row.allocation()).isEqualTo(AllocationKind.SLOT);
            assertThat(row.eventId()).isEqualTo(EVENT);
            assertThat(row.section()).isNull();
            assertThat(row.resourceId()).isNull();
            assertThat(row.amount()).isEqualTo(new BigDecimal("250.00"));
            assertThat(row.currency()).isEqualTo("TRY");
            assertThat(row.createdAt()).isEqualTo(OPENED);
            assertThat(row.expiresAt()).isEqualTo(OPENED.plusSeconds(600));
            assertThat(row.updatedAt()).isEqualTo(OPENED.plusSeconds(90));
        });
    }

    @Test
    void eachAllocationKeepsItsOwnFields() {
        BookingChange quantity = BookingEventMapper.change(
                event(BookingEventType.CREATED, new QuantityAllocation(EVENT.toString(), "FLOOR", HOLD.toString()), 1));
        BookingChange range = BookingEventMapper.change(
                event(BookingEventType.CREATED, new RangeAllocation(RESOURCE.toString(), HOLD.toString()), 1));

        assertThat(quantity).isNotNull();
        assertThat(quantity.state().allocation()).isEqualTo(AllocationKind.QUANTITY);
        assertThat(quantity.state().eventId()).isEqualTo(EVENT);
        assertThat(quantity.state().section()).isEqualTo("FLOOR");
        assertThat(range).isNotNull();
        assertThat(range.state().allocation()).isEqualTo(AllocationKind.RANGE);
        assertThat(range.state().eventId()).isNull();
        assertThat(range.state().resourceId()).isEqualTo(RESOURCE);
    }

    @Test
    void theTypeIsTheResultingStatus() {
        assertThat(statusOf(BookingEventType.CREATED)).isEqualTo(BookingStatus.PENDING_PAYMENT);
        assertThat(statusOf(BookingEventType.PAYMENT_REQUESTED)).isEqualTo(BookingStatus.PAYING);
        assertThat(statusOf(BookingEventType.CONFIRMED)).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(statusOf(BookingEventType.FAILED)).isEqualTo(BookingStatus.FAILED);
        assertThat(statusOf(BookingEventType.EXPIRED)).isEqualTo(BookingStatus.EXPIRED);
        assertThat(statusOf(BookingEventType.CANCEL_REQUESTED)).isEqualTo(BookingStatus.CANCELLING);
        assertThat(statusOf(BookingEventType.CANCELLED)).isEqualTo(BookingStatus.CANCELLED);
        // İptal reddedildi: rezervasyon onaylı kaldı (ADR-0094).
        assertThat(statusOf(BookingEventType.CANCEL_REJECTED)).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(BookingEventType.values()).hasSize(9);
    }

    /** Tanınmayan tür (üretici yeni bir tür ekledi) atlanır. */
    @Test
    void anUnknownTypeIsSkipped() {
        assertThat(BookingEventMapper.change(
                        event(BookingEventType.UNKNOWN, new SlotAllocation(EVENT.toString(), HOLD.toString()), 2)))
                .isNull();
    }

    /** Açılış anı UUIDv7'nin zamanından; başka sürümde kimlik okunamaz ({@code RPT-SYS-0001}). */
    @Test
    void theOpeningMomentComesFromTheIdentifier() {
        assertThat(BookingEventMapper.createdAt(BOOKING)).isEqualTo(OPENED);
        assertThatThrownBy(() -> BookingEventMapper.createdAt(UUID.randomUUID()))
                .isInstanceOfSatisfying(
                        SystemException.class, e -> assertThat(e.code()).isEqualTo("RPT-SYS-0001"));
    }

    private static BookingStatus statusOf(BookingEventType type) {
        BookingChange change =
                BookingEventMapper.change(event(type, new SlotAllocation(EVENT.toString(), HOLD.toString()), 1));
        assertThat(change).isNotNull();
        return change.state().status();
    }

    static BookingEvent event(BookingEventType type, Object allocation, long version) {
        return event(type, allocation, version, BOOKING.toString());
    }

    static BookingEvent event(BookingEventType type, Object allocation, long version, String booking) {
        return BookingEvent.newBuilder()
                .setEventId(MESSAGE.toString())
                .setType(type)
                .setOccurredAt(OPENED.plusSeconds(90))
                .setBookingId(booking)
                .setCustomerId(UUID.randomUUID().toString())
                .setProviderId(PROVIDER.toString())
                .setAllocation(allocation)
                .setPrice(new Money(new BigDecimal("250.00"), "TRY"))
                .setExpiresAt(OPENED.plusSeconds(600))
                .setRecipient(new Recipient("ayse@reservation.test", "tr"))
                .setVersion(version)
                .build();
    }
}
