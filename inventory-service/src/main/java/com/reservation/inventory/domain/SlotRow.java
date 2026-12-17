package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.util.regex.Pattern;

/**
 * Bölümdeki bir sıra: adı ({@code 1}, {@code AA}) ve slot sayısı. Slotlar 1'den başlayarak numaralanır; numara
 * saklanmaz, sayıdan türer.
 */
public record SlotRow(String label, int slots) {

    /** Bir sıradaki en fazla slot. */
    public static final int MAX_SLOTS = 200;

    private static final Pattern FORMAT = Pattern.compile("[A-Z0-9]{1,8}");

    public SlotRow {
        if (!FORMAT.matcher(label).matches()) {
            throw new ValidationException("INV-VAL-0020", label);
        }
        if (slots < 1 || slots > MAX_SLOTS) {
            throw new ValidationException("INV-VAL-0010", slots, MAX_SLOTS);
        }
    }
}
