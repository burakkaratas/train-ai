package com.reservation.booking.domain;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Rezervasyonun içeriği (ADR-0099): hangi yerler, kaç adet, hangi aralık. inventory'nin teklifinden, rezervasyon
 * açılırken bir kez alınır; tutma sonra silinir ama müşteri ne aldığını görür. Etkinliğin adı ve saati burada yok:
 * ertelenebilir, sahibinden okunur.
 */
public sealed interface HeldItems {

    /** Numaralı yerler, tutmadaki sırayla. */
    record Slots(List<SlotPosition> positions) implements HeldItems {

        public Slots {
            positions = List.copyOf(positions);
        }
    }

    /** Ayakta bölümden adet. */
    record Quantity(int quantity) implements HeldItems {}

    /** Kiralanan aralık: {@code from} dahil, {@code to} hariç. */
    record Range(Instant from, Instant to) implements HeldItems {

        public Range {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    /** Bir yer: bölüm, sıra, numara. */
    record SlotPosition(String section, String row, int number) {}
}
