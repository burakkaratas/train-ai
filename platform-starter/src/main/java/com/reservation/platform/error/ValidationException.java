package com.reservation.platform.error;

import org.jspecify.annotations.Nullable;

/**
 * Girdi geçersiz: istek, sistemin durumuna bakılmadan reddedilir (ör. geçmiş bir tarih). Kod tipi {@code VAL}, HTTP 400.
 *
 * <p>Alan biçimi (boş ad, negatif kapasite) önce istek DTO'sundaki Bean Validation anotasyonlarıyla denetlenir; bu
 * exception domain'in kendi değişmezleri içindir. Domain, istek hangi adapter'dan gelirse gelsin onları korur.
 */
public final class ValidationException extends ReservationException {

    private static final long serialVersionUID = 1L;

    public ValidationException(String code, @Nullable Object... args) {
        super(code, null, args);
    }
}
