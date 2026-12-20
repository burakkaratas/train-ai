package com.reservation.platform.logging;

/**
 * İsteğin üzerinde taşınan, erişim satırının ({@link AccessLogFilter}) istek bitince okuduğu değerler (ADR-0060). MDC
 * yetmez: {@code user.id} MDC'den istek bitmeden silinir, hata kodu yanıta yazılır ama isteğin kendisinde durmaz.
 */
public final class ReservationRequestAttributes {

    /** Hata yanıtının {@code errorCode}'u; hata işleyici ve güvenlik zincirinin 401/403 yazıcıları koyar. */
    public static final String ERROR_CODE = ReservationRequestAttributes.class.getName() + ".errorCode";

    /** Doğrulanmış token'ın {@code sub}'ı ({@link UserLogContextFilter}). */
    public static final String USER_ID = ReservationRequestAttributes.class.getName() + ".userId";

    private ReservationRequestAttributes() {}
}
