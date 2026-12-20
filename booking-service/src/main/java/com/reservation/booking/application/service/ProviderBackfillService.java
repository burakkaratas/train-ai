package com.reservation.booking.application.service;

import com.reservation.booking.application.port.in.ProviderBackfill;
import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.application.port.out.InventoryHolds;
import com.reservation.booking.application.port.out.Payments;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.HoldRef;
import com.reservation.platform.error.ApiCallException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Eski rezervasyonların sağlayıcısı (ADR-0057). Sağlayıcı inventory'de, rezervasyonun yeri (etkinlik ya da kaynak)
 * booking'de: booking sorar, yazar. Bir turda bütün eski rezervasyonlar bir kez gezilir, sayfa sayfa ({@value #PAGE}).
 *
 * <p><b>Sıra: önce ödeme, sonra rezervasyon.</b> Rezervasyonun satırı "doldu" işaretidir; yazıldıktan sonra bir daha
 * gezilmez. payment'a ulaşılamadan rezervasyon yazılsaydı ödemeleri hiç doldurulmazdı. Tersinde payment'a ulaşılamazsa
 * rezervasyon boş kalır, sonraki turda ikisi yeniden denenir; payment yazılmış sağlayıcıya dokunmaz.
 *
 * <p><b>Yalnızca kapanmış rezervasyon.</b> Ödeme bekleyen eski rezervasyona yeni bir ödeme açılabilir; o ödeme
 * sağlayıcısız gider (rezervasyonda yok). Rezervasyon kapanınca (ödendi, düştü) ödemeleri de bellidir, ikisi birlikte
 * doldurulur.
 *
 * <p>Aynı etkinliğin ya da kaynağın sağlayıcısı bir turda bir kez sorulur. Etkinlik ya da kaynak yoksa (silinmez;
 * olmaması bir veri hatası) rezervasyon boş kalır ve uyarı yazılır. inventory'ye ya da payment'a ulaşılamazsa tur yarıda
 * kalır; kalanlar sonraki turda.
 */
@Service
class ProviderBackfillService implements ProviderBackfill {

    /** Bir sorguda okunan rezervasyon. */
    static final int PAGE = 100;

    private static final Logger LOG = LoggerFactory.getLogger(ProviderBackfillService.class);

    private final BookingRepository bookings;
    private final InventoryHolds inventory;
    private final Payments payments;

    ProviderBackfillService(BookingRepository bookings, InventoryHolds inventory, Payments payments) {
        this.bookings = bookings;
        this.inventory = inventory;
        this.payments = payments;
    }

    /** Sağlayıcının sahibi: etkinlik (slot, adet) ya da kaynak (aralık); aynı etkinliğin iki türü aynı sağlayıcı. */
    private record Place(UUID id) {

        static Place of(HoldRef hold) {
            return new Place(
                    switch (hold) {
                        case HoldRef.Slot slot -> slot.eventId();
                        case HoldRef.Quantity quantity -> quantity.eventId();
                        case HoldRef.Range range -> range.resourceId();
                    });
        }
    }

    @Override
    public int fillProviders() {
        Map<Place, Optional<UUID>> providers = new HashMap<>();
        int filled = 0;
        @Nullable BookingId after = null;
        List<Booking> page;
        try {
            do {
                page = bookings.findWithoutProvider(after, PAGE);
                for (Booking booking : page) {
                    if (fill(booking, providers)) {
                        filled++;
                    }
                }
                after = page.isEmpty() ? after : page.getLast().id();
            } while (page.size() == PAGE);
        } catch (ApiCallException unreachable) {
            // StalePaymentJob gibi: tur yarıda kalır, kalan rezervasyonlar sonraki turda.
            // Her rezervasyonda zaman aşımını beklemek turu uzatırdı.
            LOG.warn(
                    "Sağlayıcı doldurma yarıda kaldı ({}): {} rezervasyon yazıldı, kalanı sonraki turda",
                    unreachable.code(),
                    filled);
        }
        return filled;
    }

    private boolean fill(Booking booking, Map<Place, Optional<UUID>> providers) {
        Place place = Place.of(booking.hold());
        Optional<UUID> provider = providers.computeIfAbsent(place, _ -> inventory.providerOf(booking.hold()));
        if (provider.isEmpty()) {
            LOG.warn(
                    "Rezervasyon {}: yeri ({}) inventory'de yok, sağlayıcı boş kaldı",
                    booking.id().value(),
                    place.id());
            return false;
        }
        payments.assignProvider(booking.id(), provider.get());
        return bookings.assignProvider(booking.id(), provider.get());
    }
}
