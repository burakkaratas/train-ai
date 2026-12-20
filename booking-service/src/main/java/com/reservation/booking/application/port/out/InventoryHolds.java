package com.reservation.booking.application.port.out;

import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import java.util.Optional;
import java.util.UUID;

/** Çıkış portu: inventory-service'teki tutmalar (ADR-0046). */
public interface InventoryHolds {

    /**
     * Tutmanın teklifi: tutan, fiyat, bitiş. Tutma yok, süresi doldu, satıldı ya da {@code holderId}'nin değilse 404
     * ({@code BKG-BUS-0001}); etkinlik satışta değilse 409 ({@code BKG-BUS-0002}). inventory'nin başka bir hatası ya da
     * ulaşılamaması çağırana kalır (502).
     */
    HoldQuote quote(HoldRef hold, UUID holderId);

    /**
     * Tutmayı satar (ADR-0042, ADR-0047). Tekrarlanabilir: satılmış tutmayı yeniden onaylamak aynı satışı alır.
     * Satılamazsa {@code BusinessException}: tutma yok, süresi doldu ya da başkasının (404, {@code BKG-BUS-0001});
     * etkinlik satışta değil (409, {@code BKG-BUS-0002}); yer kalmadı (409, {@code BKG-BUS-0006}). inventory'ye
     * ulaşılamazsa ya da başka bir hatası çağırana kalır (502).
     */
    void confirm(HoldRef hold, UUID holderId);

    /**
     * Tutmanın bağlı olduğu yerin sağlayıcısı (ADR-0057): slot ve adette etkinliğin sağlayıcısı, aralıkta kaynağın
     * sahibi. Sağlayıcısı yazılmamış eski rezervasyonu doldurmak için; yeni rezervasyon onu teklifle alır. Etkinlik ya da
     * kaynak yoksa boş; inventory'ye ulaşılamazsa ya da başka bir hatası çağırana kalır.
     */
    Optional<UUID> providerOf(HoldRef hold);
}
