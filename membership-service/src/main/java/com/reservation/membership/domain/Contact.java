package com.reservation.membership.domain;

import org.jspecify.annotations.Nullable;

/**
 * Üyeye ulaşma bilgisi (ADR-0106): bildirimin e-postası ve dili. Üye olurken kullanıcının token'ından alınır ve saklanır:
 * yenileme token olmadan çalışır. Kişisel veri: {@link #toString()} adresi göstermez.
 *
 * @param email yoksa bildirim gönderilmez
 * @param locale BCP 47 dil etiketi ({@code tr}, {@code en}); yoksa bildirim varsayılan dilde
 */
public record Contact(@Nullable String email, @Nullable String locale) {

    /** Ulaşma bilgisi yok: e-postasız token ya da step-15.6'dan önce açılmış üyelik. */
    public static final Contact NONE = new Contact(null, null);

    @Override
    public String toString() {
        return "Contact[email=" + (email == null ? "null" : "***") + ", locale=" + locale + "]";
    }
}
