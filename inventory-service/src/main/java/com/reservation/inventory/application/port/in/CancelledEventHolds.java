package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.EventId;

/**
 * Giriş portu: iptal edilen etkinliğin Redis'teki tutmaları (ADR-0043). İptalden sonra olay dinleyicisi çağırır.
 * Temizlik olmasa da kural bozulmaz (iptal edilen etkinliğin tutması satılamaz, yenisi alınamaz); tutmalar yalnızca
 * süreleri dolana kadar listede ve boş yer sayısında yer kaplar.
 */
public interface CancelledEventHolds {

    /** Etkinlik iptal edildiyse Redis'teki slot ve adet tutmalarını siler; değilse bir şey yapmaz. */
    void release(EventId event);
}
