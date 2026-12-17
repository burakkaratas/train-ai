package com.ticketing.event.application.port.in;

import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.HoldId;
import com.ticketing.event.domain.Requester;
import com.ticketing.event.domain.SeatHold;
import com.ticketing.event.domain.SeatId;
import java.util.List;

/** Giriş portu: koltuk tutma ve bırakma (ADR-0032). */
public interface SeatHoldCommands {

    /**
     * Koltukların hepsini birkaç dakikalığına tutar ya da hiçbirini.
     *
     * <ul>
     *   <li>Etkinlik görünmüyorsa 404 ({@code EVT-BUS-0001}); yayında değilse ({@code EVT-BUS-0009}) ya da başladıysa
     *       ({@code EVT-BUS-0010}) 409.
     *   <li>1 ile 10 arasında, tekrarsız koltuk ({@code EVT-VAL-0021}, {@code EVT-VAL-0022}); etkinlikte olmayan koltuk
     *       400 ({@code EVT-VAL-0023}).
     *   <li>Koltuklardan biri tutulmuş ya da satılmışsa 409 ({@code EVT-BUS-0011}), hiçbiri tutulmaz.
     * </ul>
     */
    SeatHold hold(EventId event, List<SeatId> seats, Requester requester);

    /**
     * Tutmayı bırakır. Tutma yoksa, süresi dolduysa ya da başkasınınsa 404 ({@code EVT-BUS-0012}): başkasının
     * tutmasının varlığı sızmaz. Redis'e ulaşılamıyor ve tabloda da yoksa 500 ({@code EVT-SYS-0001}): tutmanın olup
     * olmadığı bilinemez.
     */
    void release(EventId event, HoldId id, Requester requester);
}
