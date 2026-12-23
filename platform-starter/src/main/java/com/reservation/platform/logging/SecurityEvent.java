package com.reservation.platform.logging;

import org.slf4j.Logger;
import org.slf4j.spi.LoggingEventBuilder;

/**
 * Güvenlik olayları, OWASP Logging Vocabulary'nin adlarıyla (ADR-0060). Satır {@link LogTypes#SECURITY} işaretini
 * ({@code tags: ["security"]}), {@code event.action} ve {@code event.outcome} alanlarını taşır; Loki'de
 * {@code log_type="security"} akışına düşer ve uygulama logundan uzun saklanır (ADR-0059).
 *
 * <p>Seviye bu projede her zaman WARN. OWASP {@code authz_fail} için CRITICAL önerir; burada korunan bir yola token'sız
 * gelen her istek (tarayıcı, sağlık denetimi, tarama botu) bu olayı üretir, CRITICAL alarmı anlamsızlaşırdı. Alarm
 * eşiği Grafana'da sayıyla kurulur (bir kullanıcıdan dakikada N ret), satırın seviyesiyle değil.
 */
public enum SecurityEvent {

    /** Kimlik doğrulanamadı: token yok ya da geçersiz (imza, süre, {@code iss}, {@code aud}). */
    AUTHN_LOGIN_FAIL("authn_login_fail"),

    /** Kimlik doğrulandı ama yetki yetmedi: rol ({@code @PreAuthorize}) ya da filtre zincirinin reddi. */
    AUTHZ_FAIL("authz_fail"),

    /** İstek sınırı aşıldı (ADR-0077): çağıran başına pencerede bir satır, reddedilen her istek değil. */
    EXCESS_RATE_LIMIT_EXCEEDED("excess_rate_limit_exceeded");

    private final String action;

    SecurityEvent(String action) {
        this.action = action;
    }

    /** OWASP'ın olay adı ({@code event.action} değeri). */
    public String action() {
        return action;
    }

    /** WARN satırı, güvenlik türü ve olay alanlarıyla; çağıran alan ekler ve mesajla bitirir. */
    public LoggingEventBuilder warn(Logger log) {
        return LogEvents.event(log.atWarn().addMarker(LogTypes.SECURITY), action, EventOutcome.FAILURE);
    }
}
