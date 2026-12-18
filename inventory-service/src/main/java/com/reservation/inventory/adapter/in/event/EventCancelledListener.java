package com.reservation.inventory.adapter.in.event;

import com.reservation.inventory.application.port.in.CancelledEventHolds;
import com.reservation.inventory.domain.EventCancelled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Etkinlik iptal edildi: Redis'teki tutmaları silinir (ADR-0043). İptal işlemi commit edildikten sonra, aynı thread'de
 * çalışır; iptal geri alınırsa hiç çalışmaz. Süreç commit ile bu çağrı arasında ölürse tutmalar süreleri dolunca
 * kalkar: olayın kaybolması zarar vermez.
 */
@Component
class EventCancelledListener {

    private final CancelledEventHolds holds;

    EventCancelledListener(CancelledEventHolds holds) {
        this.holds = holds;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(EventCancelled cancelled) {
        holds.release(cancelled.eventId());
    }
}
