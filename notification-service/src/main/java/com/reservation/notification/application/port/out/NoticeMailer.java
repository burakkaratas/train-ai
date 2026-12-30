package com.reservation.notification.application.port.out;

import com.reservation.notification.domain.Notice;

/** Çıkış portu: bildirimin e-postası (ADR-0072). Metni bildirimin türü ve dili seçer. */
public interface NoticeMailer {

    /** Bildirimin alıcısına gönderir; gönderilemezse hata fırlatır. */
    void send(Notice notice, String to);
}
