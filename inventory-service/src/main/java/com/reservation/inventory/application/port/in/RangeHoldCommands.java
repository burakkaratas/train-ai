package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.RangeHold;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import java.util.UUID;

/** Giriş portu: bir kaynağı doğrudan, bir zaman aralığı için tutmak (ADR-0037). */
public interface RangeHoldCommands {

    /**
     * Kaynağın {@code range} aralığını birkaç dakikalığına tutar. Kaynak yoksa 404 ({@code INV-BUS-0006}), doğrudan
     * kiralanmıyorsa 409 ({@code INV-BUS-0014}); aralık geçmişte (400, {@code INV-VAL-0004}), adıma hizalı değil
     * ({@code INV-VAL-0029}) ya da süresi sınırların dışında ({@code INV-VAL-0030}); kaynak bu aralıkta doluysa 409
     * ({@code INV-BUS-0013}).
     */
    RangeHold hold(ResourceId resource, TimeRange range, Requester requester);

    /** Tutmayı bırakır. Yoksa, süresi geçtiyse ya da başkasınınsa 404 ({@code INV-BUS-0012}); yönetici her tutmayı bırakır. */
    void release(ResourceId resource, HoldId id, Requester requester);

    /**
     * Tutmayı satar (ADR-0042); yalnızca servisler çağırır. Aralık kalıcı olur: süresi kalkar, programda {@code SOLD}
     * görünür. Tekrarlanan onay aynı satışı döner. Kaynak yoksa 404 ({@code INV-BUS-0006}); tutma yoksa, süresi
     * dolduysa, başka bir kaynağın tutmasıysa ya da {@code holderId} tutan değilse 404 ({@code INV-BUS-0012}).
     *
     * @param holderId booking'in adına sattığı müşteri; tutanla aynı olmalı
     * @param soldBy onayı yapan servis ({@code azp})
     */
    RangeSale confirm(ResourceId resource, HoldId id, UUID holderId, String soldBy);

    /**
     * Tutmanın teklifi (ADR-0046); yalnızca servisler çağırır (booking-service, rezervasyonu açarken). Satış onayıyla
     * aynı denetimler, bir şey yazmadan:
     *
     * <ul>
     *   <li>Kaynak yoksa 404 ({@code INV-BUS-0006}).
     *   <li>Tutma yoksa, süresi dolduysa, satıldıysa ya da {@code holderId} tutan değilse 404 ({@code INV-BUS-0012}).
     * </ul>
     */
    HoldQuote quote(ResourceId resource, HoldId id, UUID holderId);
}
