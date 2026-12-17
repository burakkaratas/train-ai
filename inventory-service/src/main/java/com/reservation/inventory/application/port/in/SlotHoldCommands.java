package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import java.util.List;

/** Giriş portu: slot tutma ve bırakma (ADR-0032). */
public interface SlotHoldCommands {

    /**
     * Slotların hepsini birkaç dakikalığına tutar ya da hiçbirini.
     *
     * <ul>
     *   <li>Etkinlik görünmüyorsa 404 ({@code INV-BUS-0001}); yayında değilse ({@code INV-BUS-0009}) ya da başladıysa
     *       ({@code INV-BUS-0010}) 409.
     *   <li>1 ile 10 arasında, tekrarsız slot ({@code INV-VAL-0021}, {@code INV-VAL-0022}); etkinlikte olmayan slot
     *       400 ({@code INV-VAL-0023}).
     *   <li>Slotlardan biri tutulmuş ya da satılmışsa 409 ({@code INV-BUS-0011}), hiçbiri tutulmaz.
     * </ul>
     */
    SlotHold hold(EventId event, List<SlotId> slots, Requester requester);

    /**
     * Tutmayı bırakır. Tutma yoksa, süresi dolduysa ya da başkasınınsa 404 ({@code INV-BUS-0012}): başkasının
     * tutmasının varlığı sızmaz. Redis'e ulaşılamıyor ve tabloda da yoksa 500 ({@code INV-SYS-0001}): tutmanın olup
     * olmadığı bilinemez.
     */
    void release(EventId event, HoldId id, Requester requester);
}
