package com.reservation.platform.error;

import org.jspecify.annotations.Nullable;

/**
 * Bağımlı olunan bir servis (başka bir mikroservis, ödeme sağlayıcısı) yanıt vermedi ya da hatalı yanıt verdi. Kod tipi
 * {@code API}, HTTP 502.
 *
 * <p>Asıl hata {@code cause} olarak saklanır ve loglanır; kullanıcıya yalnızca kodun mesajı gider. 503 (geçici olarak
 * kullanılamıyor) ayrımı, circuit breaker ile birlikte step-07'de eklenecek.
 *
 * <p>Servisler arası çağrıda (ADR-0041) karşı servisin hata yanıtı {@link #remote()}'tadır: çağıran onu yakalayıp
 * kendi kararına çevirir; çevirmezse kullanıcı 502 {@code PLT-API-0002} alır.
 */
public final class ApiCallException extends ReservationException {

    private static final long serialVersionUID = 1L;

    private final @Nullable RemoteError remote;

    public ApiCallException(String code, @Nullable Throwable cause, @Nullable Object... args) {
        super(code, cause, args);
        this.remote = null;
    }

    /** Karşı servis bir hata yanıtı döndü. */
    public ApiCallException(String code, RemoteError remote) {
        super(code, null);
        this.remote = remote;
    }

    /** Karşı servisin hata yanıtı; servise ulaşılamadıysa ya da çağrı servisler arası değilse yok. */
    public @Nullable RemoteError remote() {
        return remote;
    }

    @Override
    public String getMessage() {
        return remote == null ? super.getMessage() : super.getMessage() + " " + remote;
    }
}
