package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.application.port.out.EventPoolRepository;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.QuantityHoldStore;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Found;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Full;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Held;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Missing;
import com.reservation.inventory.application.port.out.QuantityHoldStore.Unavailable;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.HeldItems;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.HoldQuote;
import com.reservation.inventory.domain.MemberBenefits;
import com.reservation.inventory.domain.Pool;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.QuantitySale;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.SystemException;
import com.reservation.platform.error.ValidationException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Adet tutma use case'leri (ADR-0040). {@link SlotHoldService}'in eşi: asıl depo Redis ({@link QuantityHoldStore}),
 * Redis'e ulaşılamazsa tablo ({@link EventPoolRepository#holdInDatabase}). İşlem yok (ADR-0033): Redis beklenirken
 * veritabanı bağlantısı tutulmaz; okumalar ve yedek yazma depoların kendi kısa işlemlerinde.
 *
 * <p><b>Sınır iki yerden gelir.</b> Havuzun kapasitesi, satılanı ve tabloda tutulanı veritabanında; Redis bunlardan
 * kalanı ({@link Pool#availableOutsideRedis}) sınır olarak alır, kendi tutmalarını o sınırın içinde sayar. Tabloyu
 * Redis'ten önce okumak, Redis kapalıyken yazılmış tutmaları Redis açılınca da saymayı sağlar.
 *
 * <p><b>İki yerin bedeli</b> slotlardakiyle aynı ({@link SlotHoldService}): Redis'teki tutmayı tablo görmez; ağ
 * bölünmesinde aynı yer iki yerde tutulabilir. Fazla satış yine olmaz: satış (step-05) havuz satırını kilitler ve
 * {@code sold <= capacity} kısıtı son savunmadır.
 */
@Service
class QuantityHoldService implements QuantityHoldCommands {

    private static final Logger LOG = LoggerFactory.getLogger(QuantityHoldService.class);

    private final EventRepository events;
    private final EventPoolRepository pools;
    private final QuantityHoldStore store;
    private final Clock clock;
    private final Duration ttl;
    private final HoldMetrics metrics;
    private final MemberHolds members;

    QuantityHoldService(
            EventRepository events,
            EventPoolRepository pools,
            QuantityHoldStore store,
            Clock clock,
            HoldProperties properties,
            HoldMetrics metrics,
            MemberHolds members) {
        this.events = events;
        this.pools = pools;
        this.store = store;
        this.clock = clock;
        this.ttl = properties.ttl();
        this.metrics = metrics;
        this.members = members;
    }

    /** Sıra: etkinlik (404, 409), adet (400), bölüm (400, 409), tablodaki boş yer, sonra Redis. */
    @Override
    public QuantityHold hold(EventId eventId, SectionCode section, int quantity, Requester requester) {
        Instant now = clock.instant();
        Event event = EventService.visible(events.findById(eventId), eventId, requester);
        event.requireHoldable(now);
        MemberBenefits benefits = members.benefits(requester.userId(), event.providerId(), now);
        event.requireSaleOpenFor(benefits, now);
        QuantityHold requested =
                QuantityHold.place(HoldId.newId(now.toEpochMilli()), event, section, requester, quantity, now, ttl);
        int limit = pool(event, section, now).availableOutsideRedis();
        if (quantity > limit) {
            throw full(quantity, limit);
        }
        QuantityHold hold =
                requested.at(QuantitySale.priceOf(requested, event).discountedBy(benefits.discountPercent()));
        QuantityHold placed = members.counted(
                hold.holderId(), event.providerId(), hold.id(), benefits, hold.expiresAt(), () -> switch (store.hold(
                        hold, limit)) {
                    case Held held -> hold;
                    case Full full -> throw full(quantity, full.available());
                    case Unavailable unavailable -> holdInDatabase(hold, now);
                });
        metrics.created(HoldMetrics.Kind.QUANTITY);
        return placed;
    }

    @Override
    public void release(EventId eventId, SectionCode section, HoldId id, Requester requester) {
        Instant now = clock.instant();
        Event event = EventService.visible(events.findById(eventId), eventId, requester);
        UUID holder;
        switch (store.find(eventId, section, id)) {
            case Found found -> {
                requireReleasable(found.hold(), requester);
                holder = found.hold().holderId();
                store.release(found.hold());
            }
            case Missing missing -> holder = releaseInDatabase(eventId, section, id, requester, now, false);
            case Unavailable unavailable -> holder = releaseInDatabase(eventId, section, id, requester, now, true);
        }
        members.release(holder, event.providerId(), id);
        metrics.released(HoldMetrics.Kind.QUANTITY);
    }

    @Override
    public Availability availability(EventId eventId, SectionCode section, Requester requester) {
        Instant now = clock.instant();
        Event event = EventService.visible(events.findById(eventId), eventId, requester);
        if (event.status() == EventStatus.DRAFT) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0008");
        }
        Pool pool = pool(event, section, now);
        OptionalInt held = store.held(eventId, section);
        if (held.isEmpty()) {
            LOG.warn("Quantity hold store unavailable, availability without its holds");
        }
        return new Availability(section, pool.capacity(), Math.max(0, pool.availableOutsideRedis() - held.orElse(0)));
    }

    /**
     * Sıra (ADR-0042): önce satış (tekrarlanan onay), sonra etkinlik, tutma (Redis, yoksa tablo), tutan, etkinliğin
     * durumu. Satış tabloda yazılır (satılan artar), sonra Redis'teki tutma bırakılır. Bu ikisinin arasında yerler iki
     * kez sayılır (satılan ve Redis'teki tutma): boş yer bir an olduğundan az görünür, fazla değil. Redis'e
     * ulaşılamazsa tutma orada süresi dolunca kalkar; o zamana kadar aynı biçimde az görünür.
     */
    @Override
    public QuantitySale confirm(EventId eventId, SectionCode section, HoldId id, UUID holderId, String soldBy) {
        Optional<QuantitySale> sold = pools.findSale(id);
        if (sold.isPresent()) {
            return soldTo(sold.get(), eventId, section, holderId);
        }
        Instant now = clock.instant();
        Event event = events.findById(eventId)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", eventId.value()));
        Optional<QuantityHold> found = held(eventId, section, id, now);
        if (found.isEmpty()) {
            // Bu arada aynı tutmanın başka bir onayı satmış olabilir: ilk bakıştan sonra satış yazıldı, tutma kalktı.
            return soldTo(pools.findSale(id).orElseThrow(() -> notFound(id)), eventId, section, holderId);
        }
        QuantityHold hold = found.get();
        if (!hold.holderId().equals(holderId)) {
            throw notFound(id);
        }
        event.requireSellable();
        QuantitySale sale = QuantitySale.of(hold, event, soldBy, now);
        switch (pools.sell(sale, now)) {
            case SOLD -> {
                store.release(hold);
                members.release(holderId, event.providerId(), id);
                metrics.confirmed(HoldMetrics.Kind.QUANTITY);
            }
            case ALREADY_SOLD -> LOG.info("Hold {} was sold by a concurrent confirmation", id);
            case LOST -> throw new BusinessException(Reason.CONFLICT, "INV-BUS-0020", hold.quantity(), section);
        }
        return soldTo(pools.findSale(id).orElseThrow(() -> notFound(id)), eventId, section, holderId);
    }

    /**
     * Onaydaki sıra, yazmadan (ADR-0046): etkinlik, tutma (Redis, yoksa tablo), tutan, etkinliğin durumu, fiyat.
     * Satılmış tutma artık tutma değil: 404. Sağlayıcı etkinliğin sağlayıcısı (ADR-0057): satan odur, kaynağın sahibi
     * değil.
     */
    @Override
    public HoldQuote quote(EventId eventId, SectionCode section, HoldId id, UUID holderId) {
        Instant now = clock.instant();
        Event event = events.findById(eventId)
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", eventId.value()));
        QuantityHold hold = held(eventId, section, id, now)
                .filter(found -> found.holderId().equals(holderId))
                .orElseThrow(() -> notFound(id));
        event.requireSellable();
        return new HoldQuote(
                hold.id(),
                hold.holderId(),
                event.providerId(),
                QuantitySale.priceOf(hold, event),
                hold.expiresAt(),
                new HeldItems.Quantity(hold.quantity()));
    }

    /**
     * Tutma: Redis'te, yoksa tabloda; hiçbirinde yoksa boş. Redis'e ulaşılamıyor, tabloda yok ve satılmamışsa 500:
     * tutma Redis'te olabilir.
     */
    private Optional<QuantityHold> held(EventId eventId, SectionCode section, HoldId id, Instant now) {
        return switch (store.find(eventId, section, id)) {
            case Found found -> Optional.of(found.hold());
            case Missing missing -> pools.findHeldInDatabase(eventId, section, id, now);
            case Unavailable unavailable -> {
                Optional<QuantityHold> inDatabase = pools.findHeldInDatabase(eventId, section, id, now);
                if (inDatabase.isEmpty() && pools.findSale(id).isEmpty()) {
                    throw new SystemException("INV-SYS-0001", null);
                }
                yield inDatabase;
            }
        };
    }

    /** Satış bu bölümün ve bu müşterinin değilse "yok": başkasının satışı sızmaz. */
    private static QuantitySale soldTo(QuantitySale sale, EventId eventId, SectionCode section, UUID holderId) {
        if (!sale.eventId().equals(eventId)
                || !sale.section().equals(section)
                || !sale.holderId().equals(holderId)) {
            throw notFound(sale.holdId());
        }
        return sale;
    }

    /** Bölümün havuzu. Etkinlikte bölüm yoksa 400; varsa ama numaralıysa (havuzu yok) 409. */
    private Pool pool(Event event, SectionCode section, Instant now) {
        Optional<Pool> pool = pools.find(event.id(), section, now);
        if (pool.isPresent()) {
            return pool.get();
        }
        if (event.prices().containsKey(section)) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0016", section);
        }
        throw new ValidationException("INV-VAL-0013", section);
    }

    private QuantityHold holdInDatabase(QuantityHold hold, Instant now) {
        LOG.warn("Quantity hold store unavailable, holding {} place(s) in the database", hold.quantity());
        int available = pools.holdInDatabase(hold, now);
        if (available < hold.quantity()) {
            // Denetimden bu yana başkası tuttu; tutma yazılmadı.
            throw full(hold.quantity(), available);
        }
        return hold;
    }

    /** Bırakılan tutmanın sahibini döner: yönetici başkasınınkini bırakabilir. */
    private UUID releaseInDatabase(
            EventId eventId, SectionCode section, HoldId id, Requester requester, Instant now, boolean storeDown) {
        Optional<QuantityHold> inDatabase = pools.findHeldInDatabase(eventId, section, id, now);
        if (inDatabase.isEmpty()) {
            // Satılmış tutma artık tutma değil: Redis'e ulaşılamasa da "yok" denebilir (ADR-0042).
            if (storeDown && pools.findSale(id).isEmpty()) {
                // Tutma Redis'te olabilir; olup olmadığı bilinmiyor. "Bırakıldı" demek yalan olurdu.
                throw new SystemException("INV-SYS-0001", null);
            }
            throw notFound(id);
        }
        requireReleasable(inDatabase.get(), requester);
        pools.releaseInDatabase(id);
        return inDatabase.get().holderId();
    }

    private static void requireReleasable(QuantityHold hold, Requester requester) {
        if (!hold.isReleasableBy(requester)) {
            throw notFound(hold.id());
        }
    }

    private static BusinessException full(int requested, int available) {
        return new BusinessException(Reason.CONFLICT, "INV-BUS-0017", requested, available);
    }

    private static BusinessException notFound(HoldId id) {
        return new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", id.value());
    }
}
