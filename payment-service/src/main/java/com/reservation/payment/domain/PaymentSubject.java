package com.reservation.payment.domain;

import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import java.util.Objects;
import java.util.UUID;

/**
 * Ödemenin konusu (ADR-0104): neyin parası. Bir konunun aynı anda en çok bir etkin ödemesi olur; sonuç konusuna göre ayrı
 * topic'e yazılır, rezervasyonun tüketicileri üyelik ücretini görmez.
 */
public sealed interface PaymentSubject {

    /**
     * Bir rezervasyon.
     *
     * @param bookingId booking-service'teki rezervasyon; yabancı anahtar yok
     */
    record Booking(UUID bookingId) implements PaymentSubject {

        public Booking {
            Objects.requireNonNull(bookingId, "bookingId");
        }
    }

    /**
     * Üyeliğin bir dönemi: her dönemin ücreti ayrı ödeme.
     *
     * @param membershipId membership-service'teki üyelik; yabancı anahtar yok
     * @param period dönemin sırası, 1'den
     */
    record MembershipPeriod(UUID membershipId, int period) implements PaymentSubject {

        public MembershipPeriod {
            Objects.requireNonNull(membershipId, "membershipId");
            if (period < 1) {
                throw new SystemException(PlatformErrorCodes.UNEXPECTED, null);
            }
        }
    }
}
