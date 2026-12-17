package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.util.regex.Pattern;

/**
 * Bölümdeki bir sıra: adı ({@code 1}, {@code AA}) ve koltuk sayısı. Koltuklar 1'den başlayarak numaralanır; numara
 * saklanmaz, sayıdan türer.
 */
public record SeatRow(String label, int seats) {

    /** Bir sıradaki en fazla koltuk. */
    public static final int MAX_SEATS = 200;

    private static final Pattern FORMAT = Pattern.compile("[A-Z0-9]{1,8}");

    public SeatRow {
        if (!FORMAT.matcher(label).matches()) {
            throw new ValidationException("INV-VAL-0020", label);
        }
        if (seats < 1 || seats > MAX_SEATS) {
            throw new ValidationException("INV-VAL-0010", seats, MAX_SEATS);
        }
    }
}
