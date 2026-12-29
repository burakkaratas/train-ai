package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.EventSlotRepository;
import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.application.port.out.SlotHoldStore.Found;
import com.reservation.inventory.application.port.out.SlotHoldStore.Held;
import com.reservation.inventory.application.port.out.SlotHoldStore.Missing;
import com.reservation.inventory.application.port.out.SlotHoldStore.Taken;
import com.reservation.inventory.application.port.out.SlotHoldStore.Unavailable;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.HeldItems;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotSale;
import com.reservation.inventory.domain.SlotStatus;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.error.ValidationException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * Slot tutma use case'leri (ADR-0032). Asıl depo Redis ({@link SlotHoldStore}); Redis'e ulaşılamazsa tutma
 * veritabanına yazılır ({@link EventSlotRepository#holdInDatabase}).
 *
 * <p><b>Neden iki yer?</b> Tutma birkaç dakikalık, çok yazılan bir kayıttır: 500 kişi aynı slota basar. Redis bunu
 * veritabanını yormadan, tek bir atomik adımda yapar. Redis kapalıyken satış durmasın diye tablo yedek: aynı kural,
 * daha yavaş.
 *
 * <p><b>İki yerin bedeli.</b> Redis'teki bir tutmayı tablo görmez. Redis'e bir kopya ulaşıp öbürü ulaşamazsa (ağ
 * bölünmesi) aynı slot iki yerde tutulabilir. Çift satış yine olmaz: satış (step-05) slot satırını kilitleyip
 * {@code AVAILABLE}'dan {@code SOLD}'a geçirir; ikinci satış satırı {@code SOLD} bulur.
 *
 * <p><b>İşlem yok (ADR-0033).</b> Redis beklenirken veritabanı bağlantısı tutulmaz. Sınıf düzeyinde {@code @Transactional}
 * varken Redis kapalıyken her tutma 1 saniyelik komut süresini bağlantıyı elinde tutarak bekliyordu: havuzun bütün
 * bağlantıları park etti, servisin veritabanına giden her isteği takıldı (yük testinde Redis'e giden istek sayısı havuz
 * boyutuna eşitti, 10 da 30 da). Okumalar ve yedek yazma kendi kısa işlemlerinde, depoların içinde.
 */
@Service
// Ayarı burada bağlar: config paketi uygulama katmanına bağımlı olamaz (ArchUnit HEXAGONAL_LAYERS).
@EnableConfigurationProperties(HoldProperties.class)
class SlotHoldService implements SlotHoldCommands {

    private static final Logger LOG = LoggerFactory.getLogger(SlotHoldService.class);

    private final EventRepository events;
    private final EventSlotRepository eventSlots;
    private final SlotHoldStore store;
    private final Clock clock;
    private final Duration ttl;
    private final HoldMetrics metrics;
    private final MemberHolds members;

    SlotHoldService(
            EventRepository events,
            EventSlotRepository eventSlots,
            SlotHoldStore store,
            Clock clock,
            HoldProperties properties,
            HoldMetrics metrics,
            MemberHolds members) {
        this.events = events;
        this.eventSlots = eventSlots;
        this.store = store;
        this.clock = clock;
        this.ttl = properties.ttl();
        this.metrics = metrics;
        this.members = members;
    }

    /**
     * Sıra: etkinlik (404, 409), istek (400), slotların tablodaki durumu (400, 409), sonra Redis. Tablodaki denetim
     * satılmış slotu ve Redis kapalıyken tabloya yazılmış tutmayı yakalar; Redis yalnızca kendi tutmalarını bilir.
     */
    @Override
    public SlotHold hold(EventId eventId, List<SlotId> slots, Requester requester) {
        Instant now = clock.instant();
        Event event = EventService.visible(events.findById(eventId), eventId, requester);
        event.requireHoldable(now);
        MemberBenefits benefits = members.benefits(requester.userId(), event.providerId(), now);
        event.requireSaleOpenFor(benefits, now);
        SlotHold requested = SlotHold.place(HoldId.newId(now.toEpochMilli()), event, requester, slots, now, ttl);
        List<EventSlot> found = eventSlots.findByIds(eventId, requested.slots(), now);
        requireAvailable(requested, found);
        SlotHold hold =
                requested.at(SlotSale.priceOf(requested, event, found).discountedBy(benefits.discountPercent()));
        SlotHold placed = members.counted(
                hold.holderId(), event.providerId(), hold.id(), benefits, hold.expiresAt(), () -> switch (store.hold(
                        hold)) {
                    case Held held -> hold;
                    case Taken taken -> throw taken(taken.slots());
                    case Unavailable unavailable -> holdInDatabase(hold, now);
                });
        metrics.created(HoldMetrics.Kind.SLOT);
        return placed;
    }

    @Override
    public void release(EventId eventId, HoldId id, Requester requester) {
        Instant now = clock.instant();
        Event event = EventService.visible(events.findById(eventId), eventId, requester);
        UUID holder;
        switch (store.find(eventId, id)) {
            case Found found -> {
                requireReleasable(found.hold(), requester);
                holder = found.hold().holderId();
                store.release(found.hold());
            }
            case Missing missing -> holder = releaseInDatabase(eventId, id, requester, now, false);
            case Unavailable unavailable -> holder = releaseInDatabase(eventId, id, requester, now, true);
        }
        members.release(holder, event.providerId(), id);
        metrics.released(HoldMetrics.Kind.SLOT);
    }

    /**
     * Sıra (ADR-0042): önce satış (tekrarlanan onay), sonra etkinlik, tutma (Redis, yoksa tablo), tutan, etkinliğin
     * durumu; satış tabloda tek işlemde yazılır, sonra Redis'teki tutma bırakılır. Redis'e ulaşılamazsa tutma orada
     * süresi dolunca kalkar: slot zaten {@code SOLD}, yeniden tutulamaz (tutma önce tabloya bakar).
     */
    @Override
    public SlotSale confirm(EventId eventId, HoldId id, UUID holderId, String soldBy) {
        Optional<SlotSale> sold = eventSlots.findSale(id);
        if (sold.isPresent()) {
            return soldTo(sold.get(), eventId, holderId);
        }
        Instant now = clock.instant();
        Event event = events.findById(eventId)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", eventId.value()));
        Optional<SlotHold> found = held(eventId, id, now);
        if (found.isEmpty()) {
            // Bu arada aynı tutmanın başka bir onayı satmış olabilir: ilk bakıştan sonra satış yazıldı, tutma kalktı.
            return soldTo(eventSlots.findSale(id).orElseThrow(() -> notFound(id)), eventId, holderId);
        }
        SlotHold hold = found.get();
        if (!hold.holderId().equals(holderId)) {
            throw notFound(id);
        }
        event.requireSellable();
        SlotSale sale = SlotSale.of(hold, event, eventSlots.findByIds(eventId, hold.slots(), now), soldBy, now);
        switch (eventSlots.sell(sale, now)) {
            case SOLD -> {
                store.release(hold);
                members.release(holderId, event.providerId(), id);
                metrics.confirmed(HoldMetrics.Kind.SLOT);
            }
            case ALREADY_SOLD -> LOG.info("Hold {} was sold by a concurrent confirmation", id);
            case LOST -> throw taken(hold.slots());
        }
        return soldTo(eventSlots.findSale(id).orElseThrow(() -> notFound(id)), eventId, holderId);
    }

    /**
     * Onaydaki sıra, yazmadan (ADR-0046): etkinlik, tutma (Redis, yoksa tablo), tutan, etkinliğin durumu, fiyat.
     * Satılmış tutma artık tutma değil: 404. Sağlayıcı etkinliğin sağlayıcısı (ADR-0057): satan odur, kaynağın sahibi
     * değil.
     */
    @Override
    public HoldQuote quote(EventId eventId, HoldId id, UUID holderId) {
        Instant now = clock.instant();
        Event event = events.findById(eventId)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", eventId.value()));
        SlotHold hold = held(eventId, id, now)
                .filter(found -> found.holderId().equals(holderId))
                .orElseThrow(() -> notFound(id));
        event.requireSellable();
        List<EventSlot> found = eventSlots.findByIds(eventId, hold.slots(), now);
        return new HoldQuote(
                hold.id(),
                hold.holderId(),
                event.providerId(),
                SlotSale.priceOf(hold, event, found),
                hold.expiresAt(),
                HeldItems.of(hold, found));
    }

    /**
     * Tutma: Redis'te, yoksa tabloda; hiçbirinde yoksa boş. Redis'e ulaşılamıyor, tabloda yok ve satılmamışsa 500:
     * tutma Redis'te olabilir.
     */
    private Optional<SlotHold> held(EventId eventId, HoldId id, Instant now) {
        return switch (store.find(eventId, id)) {
            case Found found -> Optional.of(found.hold());
            case Missing missing -> eventSlots.findHeldInDatabase(eventId, id, now);
            case Unavailable unavailable -> {
                Optional<SlotHold> inDatabase = eventSlots.findHeldInDatabase(eventId, id, now);
                if (inDatabase.isEmpty() && eventSlots.findSale(id).isEmpty()) {
                    throw new SystemException("INV-SYS-0001", null);
                }
                yield inDatabase;
            }
        };
    }

    /** Satış bu etkinliğin ve bu müşterinin değilse "yok": başkasının satışı sızmaz. */
    private static SlotSale soldTo(SlotSale sale, EventId eventId, UUID holderId) {
        if (!sale.eventId().equals(eventId) || !sale.holderId().equals(holderId)) {
            throw notFound(sale.holdId());
        }
        return sale;
    }

    private SlotHold holdInDatabase(SlotHold hold, Instant now) {
        LOG.warn(
                "Slot hold store unavailable, holding {} slot(s) in the database",
                hold.slots().size());
        if (!eventSlots.holdInDatabase(hold, now)) {
            // Denetimden bu yana biri slotlardan birini aldı. Depo yazdıklarını geri aldı: hepsi ya da hiçbiri.
            throw taken(hold.slots());
        }
        return hold;
    }

    /** Bırakılan tutmanın sahibini döner: yönetici başkasınınkini bırakabilir. */
    private UUID releaseInDatabase(EventId eventId, HoldId id, Requester requester, Instant now, boolean storeDown) {
        Optional<SlotHold> inDatabase = eventSlots.findHeldInDatabase(eventId, id, now);
        if (inDatabase.isEmpty()) {
            // Satılmış tutma artık tutma değil: Redis'e ulaşılamasa da "yok" denebilir (ADR-0042).
            if (storeDown && eventSlots.findSale(id).isEmpty()) {
                // Tutma Redis'te olabilir; olup olmadığı, kimin olduğu bilinmiyor. "Bırakıldı" demek yalan olurdu.
                throw new SystemException("INV-SYS-0001", null);
            }
            throw notFound(id);
        }
        requireReleasable(inDatabase.get(), requester);
        eventSlots.releaseInDatabase(eventId, id);
        return inDatabase.get().holderId();
    }

    private static void requireAvailable(SlotHold hold, List<EventSlot> found) {
        Set<SlotId> existing = found.stream().map(EventSlot::id).collect(Collectors.toSet());
        for (SlotId slot : hold.slots()) {
            if (!existing.contains(slot)) {
                throw new ValidationException("INV-VAL-0023", slot);
            }
        }
        List<SlotId> unavailable = found.stream()
                .filter(slot -> slot.status() != SlotStatus.AVAILABLE)
                .map(EventSlot::id)
                .toList();
        if (!unavailable.isEmpty()) {
            throw taken(unavailable);
        }
    }

    private static void requireReleasable(SlotHold hold, Requester requester) {
        if (!hold.isReleasableBy(requester)) {
            throw notFound(hold.id());
        }
    }

    private static BusinessException taken(Collection<SlotId> slots) {
        String ids = slots.stream().map(SlotId::toString).sorted().collect(Collectors.joining(", "));
        return new BusinessException(Reason.CONFLICT, "INV-BUS-0011", ids);
    }

    private static BusinessException notFound(HoldId id) {
        return new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", id.value());
    }
}
