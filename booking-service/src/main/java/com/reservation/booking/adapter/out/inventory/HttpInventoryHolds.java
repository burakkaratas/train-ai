package com.reservation.booking.adapter.out.inventory;

import com.reservation.booking.application.port.out.InventoryHolds;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.HeldItems;
import com.reservation.booking.domain.HoldQuote;
import com.reservation.booking.domain.HoldRef;
import com.reservation.booking.domain.Money;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.RemoteError;
import com.reservation.platform.error.ReservationException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.service.registry.ImportHttpServices;

/**
 * {@link InventoryHolds} portunun gerçekleştirimi: inventory'nin teklif uç noktaları (ADR-0046). Satışı saga komutla
 * yapar (ADR-0076).
 *
 * <p><b>Hata çevirisi.</b> inventory'nin kodu booking'in kullanıcısına gitmez (ADR-0041); booking kendi kararını verir.
 * Yalnızca bilinen kodlar çevrilir: tutma, etkinlik ya da kaynak yok (404) ve etkinlik satışta değil (409). Başka bir
 * hata (ör. yanlış bir yol yüzünden 404 {@code PLT-...}) "tutma yok" sayılmaz, 502 kalır: booking'in bir hatası
 * müşteriye "tutmanız yok" diye görünmesin.
 */
@Component
@ImportHttpServices(group = "inventory", types = InventoryClient.class)
class HttpInventoryHolds implements InventoryHolds {

    /** Etkinlik yok, kaynak yok, tutma yok (ya da süresi doldu, satıldı, başkasının). */
    private static final Set<String> NOT_FOUND = Set.of("INV-BUS-0001", "INV-BUS-0006", "INV-BUS-0012");

    /** Etkinlik yayında değil (iptal edildi). */
    private static final String NOT_SELLABLE = "INV-BUS-0019";

    private final InventoryClient client;

    HttpInventoryHolds(InventoryClient client) {
        this.client = client;
    }

    @Override
    public HoldQuote quote(HoldRef hold, UUID holderId) {
        InventoryClient.Quote quote;
        try {
            quote = switch (hold) {
                case HoldRef.Slot slot -> client.slotHold(slot.eventId(), slot.holdId(), holderId);
                case HoldRef.Quantity quantity ->
                    client.quantityHold(quantity.eventId(), quantity.section(), quantity.holdId(), holderId);
                case HoldRef.Range range -> client.rangeHold(range.resourceId(), range.holdId(), holderId);
            };
        } catch (ApiCallException failed) {
            throw translate(failed, hold);
        }
        return new HoldQuote(
                quote.holdId(),
                quote.holderId(),
                quote.providerId(),
                Money.of(quote.price().amount(), quote.price().currency()),
                quote.expiresAt(),
                items(quote));
    }

    /** İçerik yanıttaki dolu alandan; eski inventory sürümü hiçbirini vermez. */
    private static @Nullable HeldItems items(InventoryClient.Quote quote) {
        List<InventoryClient.Slot> slots = quote.slots();
        if (slots != null) {
            return new HeldItems.Slots(slots.stream()
                    .map(slot -> new HeldItems.SlotPosition(slot.section(), slot.row(), slot.number()))
                    .toList());
        }
        Integer quantity = quote.quantity();
        if (quantity != null) {
            return new HeldItems.Quantity(quantity);
        }
        Instant from = quote.from();
        Instant to = quote.to();
        return from != null && to != null ? new HeldItems.Range(from, to) : null;
    }

    private static ReservationException translate(ApiCallException failed, HoldRef hold) {
        RemoteError remote = failed.remote();
        @Nullable String code = remote == null ? null : remote.errorCode();
        if (remote == null || code == null) {
            return failed;
        }
        // Set.of(...).contains(null) NullPointerException atar: kodsuz yanıt (proxy sayfası) yukarıda ayrıldı.
        if (remote.status() == 404 && NOT_FOUND.contains(code)) {
            return Booking.holdNotFound(hold);
        }
        if (remote.status() == 409 && NOT_SELLABLE.equals(code)) {
            return new BusinessException(Reason.CONFLICT, "BKG-BUS-0002", hold.holdId());
        }
        return failed;
    }
}
