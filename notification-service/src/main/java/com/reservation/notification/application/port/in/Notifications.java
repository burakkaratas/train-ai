package com.reservation.notification.application.port.in;

import com.reservation.notification.domain.BookingNotice;

/** Giriş portu: rezervasyon olayının bildirimi (ADR-0072). */
public interface Notifications {

    /**
     * Bildirimi gönderir. Tekrarlanabilir: aynı olay ikinci kez gelirse bir şey yapmaz. Alıcısı yoksa gönderilmez.
     * Gönderilemezse (SMTP) hata çağırana kalır: dinleyici yeniden dener, denemeler biterse olay DLT'ye.
     */
    void notify(BookingNotice notice);
}
