package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotSale;
import java.util.List;
import java.util.UUID;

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

    /**
     * Tutmayı satar (ADR-0042); yalnızca servisler çağırır (booking-service, ödemeden sonra). Tekrarlanan onay aynı
     * satışı döner: aynı tutma iki kez satılmaz, ikinci onay hata da almaz.
     *
     * <ul>
     *   <li>Etkinlik yoksa 404 ({@code INV-BUS-0001}); yayında değilse 409 ({@code INV-BUS-0019}).
     *   <li>Tutma yoksa, süresi dolduysa, başka bir etkinliğin tutmasıysa ya da {@code holderId} tutan değilse 404
     *       ({@code INV-BUS-0012}).
     *       Redis'e ulaşılamıyor ve tabloda da yoksa 500 ({@code INV-SYS-0001}).
     *   <li>Slotlardan biri bu arada başkasına satıldıysa 409 ({@code INV-BUS-0011}), hiçbiri satılmaz.
     * </ul>
     *
     * @param holderId booking'in adına sattığı müşteri; tutanla aynı olmalı
     * @param soldBy onayı yapan servis ({@code azp})
     */
    SlotSale confirm(EventId event, HoldId id, UUID holderId, String soldBy);

    /**
     * Tutmanın teklifi (ADR-0046); yalnızca servisler çağırır (booking-service, rezervasyonu açarken). Satış onayıyla
     * aynı denetimler, bir şey yazmadan:
     *
     * <ul>
     *   <li>Etkinlik yoksa 404 ({@code INV-BUS-0001}); yayında değilse 409 ({@code INV-BUS-0019}).
     *   <li>Tutma yoksa, süresi dolduysa, satıldıysa ya da {@code holderId} tutan değilse 404 ({@code INV-BUS-0012}).
     *       Redis'e ulaşılamıyor ve tabloda da yoksa 500 ({@code INV-SYS-0001}).
     * </ul>
     */
    HoldQuote quote(EventId event, HoldId id, UUID holderId);
}
