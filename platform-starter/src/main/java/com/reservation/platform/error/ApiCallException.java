package com.reservation.platform.error;

import org.jspecify.annotations.Nullable;

/**
 * Bağımlı olunan bir servis (başka bir mikroservis, ödeme sağlayıcısı) yanıt vermedi ya da hatalı yanıt verdi. Kod tipi
 * {@code API}, HTTP 502.
 *
 * <p>Asıl hata {@code cause} olarak saklanır ve loglanır; kullanıcıya yalnızca kodun mesajı gider. 503 (geçici olarak
 * kullanılamıyor) ayrımı, circuit breaker ile birlikte step-07'de eklenecek.
 */
public final class ApiCallException extends ReservationException {

    private static final long serialVersionUID = 1L;

    public ApiCallException(String code, @Nullable Throwable cause, @Nullable Object... args) {
        super(code, cause, args);
    }
}
