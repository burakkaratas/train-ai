package com.reservation.notification.domain;

import java.util.Locale;
import java.util.Objects;

/**
 * Bildirimin alıcısı (ADR-0108): kimlik sağlayıcıdan gönderim anında okunur, hiçbir yere yazılmaz.
 *
 * @param email adres. Kişisel veri: {@link #toString()} göstermez
 * @param locale bildirimin dili
 */
public record Recipient(String email, Locale locale) {

    public Recipient {
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(locale, "locale");
    }

    @Override
    public String toString() {
        return "Recipient[email=***, locale=" + locale + "]";
    }
}
