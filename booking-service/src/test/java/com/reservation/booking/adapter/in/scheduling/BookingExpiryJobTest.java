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

/** İşler yalnızca use case'i çağırır; zamanlaması ve sonucu {@code BookingExpiryIT}'te. */
class BookingExpiryJobTest {

    /** Çağrıları kaydeden use case. */
    static final class Recording implements BookingCommands {

        final List<BookingId> expired = new ArrayList<>();
        int scans;

        @Override
        public Placement place(HoldRef hold, UUID customerId, Contact contact) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Booking pay(BookingId id, UUID customerId, String paymentMethod, String requestKey) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int expireDue() {
            scans++;
            return 3;
        }

        @Override
        public void expire(BookingId id) {
            expired.add(id);
        }
    }

    final Recording commands = new Recording();

    @Test
    void theScanAsksTheUseCaseOnce() {
        new BookingExpiryScanJob(commands).scan();

        assertThat(commands.scans).isEqualTo(1);
        assertThat(commands.expired).isEmpty();
    }

    /** Geçiş (#77): önceki sürümün tetiği yalnızca kendi rezervasyonunu verir. */
    @Test
    void aLeftoverTriggerExpiresItsBooking() {
        UUID booking = UUID.randomUUID();

        new BookingExpiryJob(commands).expire(booking.toString());

        assertThat(commands.expired).containsExactly(new BookingId(booking));
        assertThat(commands.scans).isZero();
    }
}
