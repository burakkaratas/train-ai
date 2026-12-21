package com.reservation.platform.error;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * Bağımlı olunan bir servis (başka bir mikroservis, ödeme sağlayıcısı) yanıt vermedi ya da hatalı yanıt verdi. Kod tipi
 * {@code API}, HTTP 502; devre açıkken ({@link #retryAfter()} dolu, ADR-0069) 503 ve {@code Retry-After} başlığı.
 *
 * <p>Asıl hata {@code cause} olarak saklanır ve loglanır; kullanıcıya yalnızca kodun mesajı gider.
 *
 * <p>Servisler arası çağrıda (ADR-0041) karşı servisin hata yanıtı {@link #remote()}'tadır: çağıran onu yakalayıp
 * kendi kararına çevirir; çevirmezse kullanıcı 502 {@code PLT-API-0002} alır. Ulaşılamama ve 503 platformda yeniden
 * denenir, çağıran bitmiş sonucu görür (ADR-0069).
 */
public final class ApiCallException extends ReservationException {

    private static final long serialVersionUID = 1L;

    private final @Nullable RemoteError remote;

    private final @Nullable Duration retryAfter;

    public ApiCallException(String code, @Nullable Throwable cause, @Nullable Object... args) {
        super(code, cause, args);
        this.remote = null;
        this.retryAfter = null;
    }

    /** Karşı servis bir hata yanıtı döndü. */
    public ApiCallException(String code, RemoteError remote) {
        super(code, null);
        this.remote = remote;
        this.retryAfter = null;
    }

    /**
     * Karşı servis geçici olarak kullanılamıyor (devre açık, ADR-0069): çağrı denenmedi. Yanıt 503, {@code Retry-After}
     * başlığı {@code retryAfter}.
     */
    public ApiCallException(String code, @Nullable Throwable cause, Duration retryAfter) {
        super(code, cause);
        this.remote = null;
        this.retryAfter = retryAfter;
    }

    /** Karşı servisin hata yanıtı; servise ulaşılamadıysa ya da çağrı servisler arası değilse yok. */
    public @Nullable RemoteError remote() {
        return remote;
    }

    /** Devre açıkken ne kadar sonra yeniden denenebileceği; devre açık değilse yok. */
    public @Nullable Duration retryAfter() {
        return retryAfter;
    }

    /** Geçici olarak kullanılamıyor (503); değilse 502. */
    public boolean isUnavailable() {
        return retryAfter != null;
    }

    @Override
    public String getMessage() {
        return remote == null ? super.getMessage() : super.getMessage() + " " + remote;
    }
}
