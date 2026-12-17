package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.util.regex.Pattern;

/**
 * Kaynağın bir bölümü: {@code A}, {@code BALKON}, {@code VIP-1}. Büyük harf, rakam ve tire; en çok 16 karakter. Kod
 * koltuğun adının bir parçasıdır ({@code A / 12 / 7}) ve Redis anahtarına girer (step-04.4); boşluk ve iki nokta
 * içermez.
 */
public record SectionCode(String value) implements Comparable<SectionCode> {

    private static final Pattern FORMAT = Pattern.compile("[A-Z0-9][A-Z0-9-]{0,15}");

    public SectionCode {
        if (!FORMAT.matcher(value).matches()) {
            throw new ValidationException("INV-VAL-0019", value);
        }
    }

    @Override
    public int compareTo(SectionCode other) {
        return value.compareTo(other.value);
    }

    @Override
    public String toString() {
        return value;
    }
}
