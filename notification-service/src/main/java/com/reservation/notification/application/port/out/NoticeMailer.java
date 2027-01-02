package com.reservation.notification.application.port.out;

import com.reservation.notification.domain.Notice;
import com.reservation.notification.domain.Recipient;

/** Çıkış portu: bildirimin e-postası (ADR-0072). Metni bildirimin türü ve alıcının dili seçer. */
public interface NoticeMailer {

    /** Bildirimin alıcısına gönderir; gönderilemezse hata fırlatır. */
    void send(Notice notice, Recipient to);
}
