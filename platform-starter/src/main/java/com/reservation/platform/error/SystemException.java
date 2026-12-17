package com.reservation.platform.error;

import org.jspecify.annotations.Nullable;

/**
 * Sistemin kendi hatası: yapılandırma eksik, olmaması gereken bir durum oluştu. Kullanıcı isteğini değiştirerek
 * düzeltemez. Kod tipi {@code SYS}, HTTP 500.
 *
 * <p>Ayrıntı ({@code cause} ve parametreler) loga yazılır; kullanıcıya yalnızca kodun genel mesajı ve {@code traceId}
 * gider. Destek ekibi traceId ile logdaki kaydı bulur.
 */
public final class SystemException extends ReservationException {

    private static final long serialVersionUID = 1L;

    public SystemException(String code, @Nullable Throwable cause, @Nullable Object... args) {
        super(code, cause, args);
    }
}
