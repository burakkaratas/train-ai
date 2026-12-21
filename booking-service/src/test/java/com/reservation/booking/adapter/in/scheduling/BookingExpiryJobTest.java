package com.reservation.booking.adapter.in.scheduling;

import static org.assertj.core.api.Assertions.assertThat;

import com.reservation.booking.application.port.in.BookingCommands;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.Contact;
import com.reservation.booking.domain.HoldRef;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** İş yalnızca tetiğin rezervasyonunu use case'e verir; zamanlaması ve sonucu {@code BookingExpiryIT}'te. */
class BookingExpiryJobTest {

    @Test
    void theJobExpiresTheBookingOfItsTrigger() {
        List<BookingId> expired = new ArrayList<>();
        BookingCommands commands = new BookingCommands() {
            @Override
            public Placement place(HoldRef hold, UUID customerId, Contact contact) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Booking pay(BookingId id, UUID customerId, String paymentMethod, String requestKey) {
                throw new UnsupportedOperationException();
            }

            @Override
            public void expire(BookingId id) {
                expired.add(id);
            }
        };
        UUID booking = UUID.randomUUID();

        new BookingExpiryJob(commands).expire(booking.toString());

        assertThat(expired).containsExactly(new BookingId(booking));
    }
}
