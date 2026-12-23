package com.reservation.reporting.domain;

import com.reservation.platform.error.ValidationException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Keyset sayfalamanın imleci (ADR-0081): önceki sayfanın son satırının sıralama anahtarı, {@code (createdAt, bookingId)}.
 * Sonraki sayfa bu anahtardan büyük satırlarla başlar: sayfa numarası yok, derin sayfa da ilk sayfa kadar ucuz, araya
 * yeni satır girince kayma olmaz. İstemci değeri açmaz, olduğu gibi geri yollar (Base64URL).
 */
public record BookingCursor(Instant createdAt, UUID bookingId) {

    private static final char SEPARATOR = '~';

    public String encode() {
        String plain = createdAt.toEpochMilli() + String.valueOf(SEPARATOR) + bookingId;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    /** İstemcinin geri yolladığı imleç; okunamazsa {@code RPT-VAL-0003} (400). */
    public static BookingCursor decode(String value) {
        try {
            String plain = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
            // Ayırıcı yoksa indexOf -1: substring sınır dışı hatası verir, o da okunamayan imleç.
            int separator = plain.indexOf(SEPARATOR);
            return new BookingCursor(
                    Instant.ofEpochMilli(Long.parseLong(plain.substring(0, separator))),
                    UUID.fromString(plain.substring(separator + 1)));
        } catch (IllegalArgumentException | IndexOutOfBoundsException unreadable) {
            throw new ValidationException("RPT-VAL-0003");
        }
    }
}
