package com.reservation.notification.application.port.in;

import com.reservation.notification.domain.Notice;

/** Giriş portu: olayın bildirimi, rezervasyonun ya da üyeliğin (ADR-0072, ADR-0106). */
public interface Notifications {

    /**
     * Bildirimi gönderir. Tekrarlanabilir: aynı olay ikinci kez gelirse bir şey yapmaz. Hesabı silinmiş müşteriye
     * gönderilmez (ADR-0108). Gönderilemezse (SMTP) ya da alıcı okunamazsa (Keycloak) hata çağırana kalır: dinleyici yeniden dener, denemeler biterse olay DLT'ye.
     */
    void notify(Notice notice);
}
