package com.reservation.notification.adapter.in.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.reservation.events.booking.BookingEvent;
import com.reservation.events.booking.BookingEventType;
import com.reservation.events.booking.Money;
import com.reservation.events.booking.Recipient;
import com.reservation.events.booking.SlotAllocation;
import com.reservation.notification.application.port.in.Notifications;
import com.reservation.notification.domain.BookingNotice;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Dinleyici olayı bildirime çevirip giriş portuna verir; bu sürümün tanımadığı türü atlar (ADR-0072). */
class BookingEventListenerTest {

    private final Notifications notifications = mock(Notifications.class);
    private final BookingEventListener listener = new BookingEventListener(notifications);

    @Test
    void aKnownEventBecomesANotice() {
        BookingEvent event = event(BookingEventType.CONFIRMED);

        listener.on(event);

        ArgumentCaptor<BookingNotice> notice = ArgumentCaptor.forClass(BookingNotice.class);
        verify(notifications).notify(notice.capture());
        assertThat(notice.getValue().bookingId()).hasToString(event.getBookingId());
    }

    @Test
    void anUnknownTypeIsSkipped() {
        listener.on(event(BookingEventType.UNKNOWN));

        verify(notifications, never()).notify(any());
    }

    private static BookingEvent event(BookingEventType type) {
        return BookingEvent.newBuilder()
                .setEventId(UUID.randomUUID().toString())
                .setType(type)
                .setOccurredAt(Instant.parse("2026-12-21T10:00:00Z"))
                .setBookingId(UUID.randomUUID().toString())
                .setCustomerId(UUID.randomUUID().toString())
                .setProviderId(UUID.randomUUID().toString())
                .setAllocation(new SlotAllocation(
                        UUID.randomUUID().toString(), UUID.randomUUID().toString()))
                .setPrice(new Money(new BigDecimal("250.00"), "TRY"))
                .setExpiresAt(Instant.parse("2026-12-21T10:10:00Z"))
                .setRecipient(new Recipient("john@reservation.test", "en"))
                .build();
    }
}
