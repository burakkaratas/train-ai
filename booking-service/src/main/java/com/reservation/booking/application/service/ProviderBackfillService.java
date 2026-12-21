package com.reservation.booking.application.service;

import com.reservation.booking.application.port.in.ProviderBackfill;
import com.reservation.booking.application.port.out.BookingRepository;
import com.reservation.booking.application.port.out.InventoryHolds;
import com.reservation.booking.application.port.out.Payments;
import com.reservation.booking.domain.Booking;
import com.reservation.booking.domain.BookingId;
import com.reservation.booking.domain.HoldRef;
import com.reservation.platform.error.ApiCallException;
import com.reservation.platform.error.PlatformErrorCodes;
import com.reservation.platform.error.SystemException;
import io.opentelemetry.context.Context;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.StructuredTaskScope;
import java.util.concurrent.StructuredTaskScope.Joiner;
import java.util.stream.Gatherers;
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

    /** Aynı anda inventory'ye sorulan yer sayısı (bir kapsamın alt görevleri). */
    static final int LOOKUPS = 8;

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
                askProviders(page, providers);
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
        } catch (InterruptedException interrupted) {
            // İş kapanırken (Quartz scheduler durur) kesildi: bayrak geri konur, kalanlar sonraki turda.
            Thread.currentThread().interrupt();
            LOG.warn("Sağlayıcı doldurma kesildi: {} rezervasyon yazıldı, kalanı sonraki turda", filled);
        }
        return filled;
    }

    /**
     * Sayfadaki henüz sorulmamış yerler inventory'ye paralel sorulur (ADR-0065). Yerler {@value #LOOKUPS}'lik pencerelere
     * bölünür (Stream Gatherers, JEP 485: {@code windowFixed}); her pencere bir {@link StructuredTaskScope} (Structured
     * Concurrency, JEP 505): her yer bir alt görev, kapsam hepsini bekler. {@code allSuccessfulOrThrow}: bir soru düşünce
     * (inventory'ye ulaşılamıyor) penceredeki kardeşler iptal edilir (kesilir) ve kapsam o hatayla kapanır; tur, eskiden
     * sıralı sorarken olduğu gibi yarıda kalır, ama takılan bir kardeşin zaman aşımı beklenmez. Pencere, aynı anda açılan
     * bağlantıyı sınırlar: 100 rezervasyonluk sayfa inventory'ye 100 istek birden atmaz.
     *
     * <p>Alt görevler iş parçacığına bağlı bağlamı ({@code ThreadLocal}: OpenTelemetry {@code Context}, MDC) miras
     * almaz; iz bağlamı açıkça sarılır ki inventory'ye giden istekler işin izinde kalsın. Scoped Value'lar miras kalır
     * (JEP 506), burada bağlı değer yok.
     */
    private void askProviders(List<Booking> page, Map<Place, Optional<UUID>> providers) throws InterruptedException {
        Map<Place, HoldRef> unknown = new LinkedHashMap<>();
        for (Booking booking : page) {
            Place place = Place.of(booking.hold());
            if (!providers.containsKey(place)) {
                unknown.putIfAbsent(place, booking.hold());
            }
        }
        Context trace = Context.current();
        for (List<Map.Entry<Place, HoldRef>> window : unknown.entrySet().stream()
                .gather(Gatherers.windowFixed(LOOKUPS))
                .toList()) {
            try (var scope = StructuredTaskScope.open(Joiner.<Lookup>allSuccessfulOrThrow())) {
                for (Map.Entry<Place, HoldRef> entry : window) {
                    scope.fork(trace.wrap(() -> new Lookup(entry.getKey(), inventory.providerOf(entry.getValue()))));
                }
                scope.join()
                        .forEach(subtask -> providers.put(
                                subtask.get().place(), subtask.get().provider()));
            } catch (StructuredTaskScope.FailedException failed) {
                // Alt görevin hatası kapsamın hatasına sarılır; çağırana alt görevinki (ApiCallException) gider.
                Throwable cause = Objects.requireNonNullElse(failed.getCause(), failed);
                throw switch (cause) {
                    case RuntimeException runtime -> runtime;
                    case Throwable checked -> new SystemException(PlatformErrorCodes.UNEXPECTED, checked);
                };
            }
        }
    }

    /** Bir yerin sağlayıcısı; yer inventory'de yoksa boş. */
    private record Lookup(Place place, Optional<UUID> provider) {}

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
