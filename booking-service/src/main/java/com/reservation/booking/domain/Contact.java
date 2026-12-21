package com.reservation.booking.domain;

import org.jspecify.annotations.Nullable;

/**
 * Rezervasyonu açan kullanıcıya ulaşma bilgisi (ADR-0072): bildirimin e-postası ve dili. Rezervasyon açılırken
 * kullanıcının token'ından ({@code email}, {@code locale}) alınır ve saklanır: sonraki olaylar (ödeme, süre aşımı) token
 * olmadan yayınlanır. Kişisel veri: {@link #toString()} adresi göstermez, olay loglarına yazılmaz.
 *
 * @param email yoksa bildirim gönderilmez
 * @param locale BCP 47 dil etiketi ({@code tr}, {@code en}); yoksa bildirim varsayılan dilde
 */
public record Contact(@Nullable String email, @Nullable String locale) {

    /** Ulaşma bilgisi olmayan kullanıcı (servis hesabı, e-postasız token). */
    public static final Contact NONE = new Contact(null, null);

    @Override
    public String toString() {
        return "Contact[email=" + (email == null ? "null" : "***") + ", locale=" + locale + "]";
    }
}
