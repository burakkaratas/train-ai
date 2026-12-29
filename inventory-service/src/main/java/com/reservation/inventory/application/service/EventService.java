package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.EventCommands;
import com.reservation.inventory.application.port.in.EventQueries;
import com.reservation.inventory.application.port.out.CatalogEvents;
import com.reservation.inventory.application.port.out.CatalogEvents.EventChange;
import com.reservation.inventory.application.port.out.EventPoolRepository;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.EventSlotRepository;
import com.reservation.inventory.application.port.out.ResourceOccupancy;
import com.reservation.inventory.application.port.out.ResourceRepository;
import com.reservation.inventory.application.port.out.SlotHoldStore;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventCancelled;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotStatus;
import com.reservation.inventory.domain.TimeRange;
import com.reservation.platform.audit.AuditTrail;
import com.reservation.platform.concurrency.ExpectedVersion;
import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Etkinlik use case'leri. Giriş portlarını uygular, çıkış portunu ({@link EventRepository}) kullanır.
 *
 * <p>Saat bir {@link Clock} olarak enjekte edilir: testlerde {@code Clock.fixed(...)} ile zaman sabitlenir.
 *
 * <p><b>İşlem (transaction) sınırı use case'tir (ADR-0024).</b> Bir komut "oku, domain kuralını uygula, yaz"dır; bu üç
 * adım tek bir işlemde olmalıdır. Sorgular {@code readOnly}: Hibernate değişiklik aramaz (flush yok), bağlantı salt
 * okunur açılır. Sınıf düzeyindeki varsayılan yazar; sorgu metotları onu daraltır.
 */
@Service
@Transactional
class EventService implements EventCommands, EventQueries {

    private static final Logger LOG = LoggerFactory.getLogger(EventService.class);

    private final EventRepository events;
    private final ResourceRepository resources;
    private final EventSlotRepository eventSlots;
    private final EventPoolRepository pools;
    private final ResourceOccupancy occupancy;
    private final SlotHoldStore holds;
    private final ApplicationEventPublisher publisher;
    private final CatalogEvents catalog;
    private final Clock clock;

    EventService(
            EventRepository events,
            ResourceRepository resources,
            EventSlotRepository eventSlots,
            EventPoolRepository pools,
            ResourceOccupancy occupancy,
            SlotHoldStore holds,
            ApplicationEventPublisher publisher,
            CatalogEvents catalog,
            Clock clock) {
        this.events = events;
        this.resources = resources;
        this.eventSlots = eventSlots;
        this.pools = pools;
        this.occupancy = occupancy;
        this.holds = holds;
        this.publisher = publisher;
        this.catalog = catalog;
        this.clock = clock;
    }

    @Override
    public Event create(CreateEventCommand command, Requester requester) {
        Instant now = clock.instant();
        Resource resource = ResourceService.find(resources, command.resourceId());
        resource.requireOpen();
        Event draft = Event.draft(
                EventId.newId(now.toEpochMilli()),
                requester,
                command.name(),
                resource,
                command.startsAt(),
                command.endsAt(),
                command.prices(),
                now);
        Event event = draft.openingSaleAt(command.saleOpensAt());
        events.add(event);
        AuditTrail.target(event.id().value());
        AuditTrail.changed(null, EventAudit.of(event));
        return event;
    }

    /**
     * Önce kaynak kaplanır, sonra slotlar ve ayakta bölümlerin havuzları oluşur (ADR-0036, ADR-0040). Çakışmada 409
     * fırlar, işlem geri alınır: etkinlik taslak kalır, slot ve havuz oluşmaz.
     */
    @Override
    public Event publish(EventId id, ExpectedVersion expected, Requester requester) {
        Event published = update(id, expected, requester, event -> event.publish(requester));
        occupy(published);
        eventSlots.createFor(published);
        pools.createFor(published);
        catalog.eventChanged(published, EventChange.PUBLISHED, clock.instant());
        return published;
    }

    /**
     * Yayınlanmış etkinlik ertelenirse eski aralık bırakılır, yeni aralık kaplanır; ikisi aynı işlemde. Yeni aralık
     * başka bir etkinlikle kesişirse 409 ve işlem geri alınır: eski aralık da geri gelir. Etkinliğin eski aralığı yeni
     * aralığıyla kesişebilir (bir saat ileri almak): önce bıraktığı için kendisiyle çakışmaz.
     */
    @Override
    public Event reschedule(EventId id, Instant newStartsAt, ExpectedVersion expected, Requester requester) {
        Event rescheduled =
                update(id, expected, requester, event -> event.reschedule(newStartsAt, clock.instant(), requester));
        if (rescheduled.status() == EventStatus.PUBLISHED) {
            occupancy.release(id);
            occupy(rescheduled);
            catalog.eventChanged(rescheduled, EventChange.RESCHEDULED, clock.instant());
        }
        return rescheduled;
    }

    /**
     * İptal edilen etkinlik kaynağı bırakır: aynı aralıkta başka bir etkinlik yayınlanabilir. Kaynak aynı işlemde
     * bırakılır (kuralın parçası); Redis'teki tutmalar ise {@link EventCancelled} olayıyla, işlem commit edildikten
     * sonra silinir (ADR-0043): Redis işlemin içinde beklenmez, iptal geri alınırsa tutmalar yerinde kalır.
     */
    @Override
    public Event cancel(EventId id, ExpectedVersion expected, Requester requester) {
        Event cancelled = update(id, expected, requester, event -> event.cancel(requester));
        occupancy.release(id);
        publisher.publishEvent(new EventCancelled(id));
        catalog.eventChanged(cancelled, EventChange.CANCELLED, clock.instant());
        return cancelled;
    }

    private void occupy(Event event) {
        TimeRange range = event.occupancyOn(ResourceService.find(resources, event.resourceId()));
        if (!occupancy.occupy(event.resourceId(), event.id(), range, clock.instant())) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0013", range.start(), range.end());
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Event get(EventId id, Requester requester) {
        return visible(events.findById(id), id, requester);
    }

    @Override
    @Transactional(readOnly = true)
    public EventPage list(@Nullable EventId after, int limit, Requester requester) {
        // Bir fazla oku: limit+1. eleman varsa sonraki sayfa da var demektir (ayrı bir COUNT sorgusu gerekmez).
        return page(events.findAfter(after, limit + 1, requester), limit);
    }

    @Override
    @Transactional(readOnly = true)
    public EventPage listOwned(@Nullable EventId before, int limit, Requester requester) {
        return page(events.findOwnedBefore(before, limit + 1, requester.asProvider()), limit);
    }

    private static EventPage page(List<Event> found, int limit) {
        if (found.size() <= limit) {
            return new EventPage(found, null);
        }
        List<Event> page = found.subList(0, limit);
        return new EventPage(List.copyOf(page), page.getLast().id());
    }

    /**
     * İşlem dışında (ADR-0033): Redis'teki tutmalar ({@link #withHolds}) beklenirken veritabanı bağlantısı tutulmaz.
     * Etkinlik ve slotlar depoların kendi kısa okuma işlemlerinde okunur.
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SectionSlots slots(EventId id, SectionCode section, Requester requester) {
        Event event = visible(events.findById(id), id, requester);
        if (event.status() == EventStatus.DRAFT) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0008");
        }
        Money price = event.prices().get(section);
        if (price == null) {
            throw new ValidationException("INV-VAL-0013", section);
        }
        Instant now = clock.instant();
        List<EventSlot> slots = eventSlots.findBySection(id, section, now);
        if (slots.isEmpty() && pools.find(id, section, now).isPresent()) {
            // Ayakta bölüm (ADR-0040): slotu yok, havuzundan adet tutulur. Boş liste "hepsi satıldı" gibi okunurdu.
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0018", section);
        }
        return new SectionSlots(section, price, withHolds(id, slots));
    }

    /**
     * Tablodan okunan slotlara Redis'teki tutmaları ekler (ADR-0032): boş görünen slotlardan Redis'te tutulmuş
     * olanlar {@code HELD}. Tek bir {@code MGET}. Redis'e ulaşılamazsa liste tutmalar olmadan döner: liste Redis'e
     * bağlı değil; tutulmuş bir slotu seçen tutarken 409 alır.
     */
    private List<EventSlot> withHolds(EventId id, List<EventSlot> slots) {
        List<SlotId> available = slots.stream()
                .filter(slot -> slot.status() == SlotStatus.AVAILABLE)
                .map(EventSlot::id)
                .toList();
        if (available.isEmpty()) {
            return slots;
        }
        Optional<Set<SlotId>> held = holds.heldAmong(id, available);
        if (held.isEmpty()) {
            LOG.warn("Slot hold store unavailable, listing slots without their holds");
            return slots;
        }
        Set<SlotId> heldSlots = held.get();
        return slots.stream()
                .map(slot -> heldSlots.contains(slot.id())
                        ? new EventSlot(slot.id(), slot.section(), slot.row(), slot.number(), SlotStatus.HELD)
                        : slot)
                .toList();
    }

    /**
     * Komutun iskeleti: kilitle ve oku, sürümü denetle, domain komutunu uygula, yaz (ADR-0028).
     *
     * <ul>
     *   <li><b>Kilit:</b> {@code findForUpdate} satırı işlem bitene kadar kilitler. Aynı etkinliğe aynı anda gelen ikinci
     *       komut burada bekler; ilki bitince güncel hâli okur ve kuralı ona uygular. Kilit olmasaydı ikisi de eski hâli
     *       okur, ikincinin {@code UPDATE}'i ilkinin yazdığını ezerdi (kayıp güncelleme).
     *   <li><b>Görünürlük:</b> göremediği etkinlik kullanıcı için yoktur (404); var olduğunu bile öğrenmez.
     *   <li><b>Sürüm:</b> istemci {@code If-Match} gönderdiyse ve etkinlik o sürümden bu yana değiştiyse 412. Kilit
     *       aynı anda gelen istekleri sıraya koyar; sürüm, dakikalar önce okunmuş eski bir hâle dayanan isteği yakalar.
     *   <li><b>Domain:</b> görebildiği ama yönetemediği etkinlikte 403, durum uygun değilse 409.
     * </ul>
     *
     * <p>Denetim kaydı (ADR-0088): hedef ilk iş olarak söylenir, reddedilen denemede de görünür; önce ve sonra yazımdan
     * sonra. Komutun yazımdan sonraki adımı (kaynağı kaplamak) reddederse kayıtta önce/sonra olmaz: hiçbiri kalmadı.
     */
    private Event update(EventId id, ExpectedVersion expected, Requester requester, UnaryOperator<Event> change) {
        AuditTrail.target(id.value());
        Event current = visible(events.findForUpdate(id), id, requester);
        expected.check(current.version());
        Event changed = events.update(change.apply(current));
        AuditTrail.changed(EventAudit.of(current), EventAudit.of(changed));
        return changed;
    }

    static Event visible(Optional<Event> found, EventId id, Requester requester) {
        return found.filter(event -> event.isVisibleTo(requester))
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", id.value()));
    }
}
