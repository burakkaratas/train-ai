package com.reservation.saga.application.port.in;

import com.reservation.saga.domain.BookingSnapshot;
import com.reservation.saga.domain.Reply;
import java.util.UUID;

/** Saga'nın girişleri (ADR-0076, ADR-0094). Hepsi tekrarlanabilir: Kafka en az bir kez getirir. */
public interface Sagas {

    /** Ödeme istendi: saga açılır ve payment'a CHARGE gider. Aynı anahtarla ikinci kez gelirse bir şey yapmaz. */
    void start(BookingSnapshot booking);

    /**
     * İptal istendi (ADR-0094): saga açılır ve inventory'ye RELEASE_SALE gider. Aynı anahtarla (rezervasyonun kimliği ve
     * sürümü) ikinci kez gelirse bir şey yapmaz.
     *
     * @param paymentId iade edilecek ödeme
     * @param reason iptalin nedeni (CUSTOMER, EVENT_CANCELLED, RESOURCE_CLOSED); inventory'nin iade kuralı ona bakar
     */
    void startCancellation(BookingSnapshot booking, UUID paymentId, String reason);

    /** Katılımcının yanıtı: rezervasyonun etkin saga'sı varsa ve yanıt onun beklediğiyse ilerler, yoksa atlanır. */
    void reply(UUID bookingId, Reply reply);

    /**
     * Son tarihi geçen saga'ların komutunu yeniden gönderir (zaman aşımı işi çağırır).
     *
     * @return yeniden gönderilen komut sayısı
     */
    int resendOverdue();
}
