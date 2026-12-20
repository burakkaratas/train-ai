package com.reservation.platform.logging;

/**
 * Log satırındaki alan adları (ADR-0060): ECS'nin adları, beş projede aynı yazım. Alan {@code addKeyValue} ya da MDC ile
 * ayrı bir anahtar olarak yazılır, mesaja gömülmez; Loki ve Grafana onu adıyla sorgular.
 *
 * <p>Boot'un ECS biçimleyicisi noktalı anahtarı iç içe nesne yazar ({@code "event":{"action":...}}). Biçimleyicinin kendi
 * yazdığı adlar ({@code log}, {@code process}, {@code service}, {@code error}, {@code ecs}, {@code tags}) burada yok:
 * {@code error.code} gibi bir anahtar biçimleyicininkiyle çakışır ve satır hiç yazılmaz (ADR-0018). Hata kodu bu yüzden
 * {@link #ERROR_CODE} adıyla, yanıttaki alanla aynı.
 */
public final class LogFields {

    /** Olayın kararlı adı: iş olayı noktalı ({@code booking.confirm}), güvenlik olayı OWASP adıyla ({@code authz_fail}). */
    public static final String EVENT_ACTION = "event.action";

    /** {@code success}, {@code failure} ya da {@code unknown} ({@link EventOutcome}). */
    public static final String EVENT_OUTCOME = "event.outcome";

    /** Olayın süresi, nanosaniye (ECS). */
    public static final String EVENT_DURATION = "event.duration";

    /** Yanıttaki {@code errorCode} ile aynı değer ve aynı ad (ADR-0016, ADR-0018). */
    public static final String ERROR_CODE = "errorCode";

    /** Token'ın {@code sub}'ı; kullanıcı adı ve e-posta loga girmez (ADR-0018). */
    public static final String USER_ID = "user.id";

    public static final String HTTP_REQUEST_METHOD = "http.request.method";
    public static final String HTTP_RESPONSE_STATUS_CODE = "http.response.status_code";

    /** Eşleşen yol şablonu ({@code /api/v1/bookings/{id}}) ya da gateway'de rota; OpenTelemetry'nin adı, ECS'de yok. */
    public static final String HTTP_ROUTE = "http.route";

    /** İsteğin yolu, sorgu dizgesi olmadan: sorgu parametreleri sır taşıyabilir. */
    public static final String URL_PATH = "url.path";

    private LogFields() {}
}
