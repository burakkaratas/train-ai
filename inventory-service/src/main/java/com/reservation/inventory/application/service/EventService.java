package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.EventCommands;
import com.reservation.inventory.application.port.in.EventQueries;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.EventSeatRepository;
import com.reservation.inventory.application.port.out.SeatHoldStore;
import com.reservation.inventory.application.port.out.VenueRepository;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSeat;
import com.reservation.inventory.domain.EventStatus;
import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SeatId;
import com.reservation.inventory.domain.SeatStatus;
import com.reservation.inventory.domain.SectionCode;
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
    private final VenueRepository venues;
    private final EventSeatRepository eventSeats;
    private final SeatHoldStore holds;
    private final Clock clock;

    EventService(
            EventRepository events,
            VenueRepository venues,
            EventSeatRepository eventSeats,
            SeatHoldStore holds,
            Clock clock) {
        this.events = events;
        this.venues = venues;
        this.eventSeats = eventSeats;
        this.holds = holds;
        this.clock = clock;
    }

    @Override
    public Event create(CreateEventCommand command, Requester requester) {
        Instant now = clock.instant();
        Event event = Event.draft(
                EventId.newId(now.toEpochMilli()),
                requester,
                command.name(),
                VenueService.find(venues, command.venueId()),
                command.startsAt(),
                command.prices(),
                now);
        events.add(event);
        return event;
    }

    @Override
    public Event publish(EventId id, ExpectedVersion expected, Requester requester) {
        Event published = update(id, expected, requester, event -> event.publish(requester));
        eventSeats.createFor(published);
        return published;
    }

    @Override
    public Event reschedule(EventId id, Instant newStartsAt, ExpectedVersion expected, Requester requester) {
        return update(id, expected, requester, event -> event.reschedule(newStartsAt, clock.instant(), requester));
    }

    @Override
    public Event cancel(EventId id, ExpectedVersion expected, Requester requester) {
        return update(id, expected, requester, event -> event.cancel(requester));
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
        List<Event> found = events.findAfter(after, limit + 1, requester);
        if (found.size() <= limit) {
            return new EventPage(found, null);
        }
        List<Event> page = found.subList(0, limit);
        return new EventPage(List.copyOf(page), page.getLast().id());
    }

    /**
     * İşlem dışında (ADR-0033): Redis'teki tutmalar ({@link #withHolds}) beklenirken veritabanı bağlantısı tutulmaz.
     * Etkinlik ve koltuklar depoların kendi kısa okuma işlemlerinde okunur.
     */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public SectionSeats seats(EventId id, SectionCode section, Requester requester) {
        Event event = visible(events.findById(id), id, requester);
        if (event.status() == EventStatus.DRAFT) {
            throw new BusinessException(Reason.CONFLICT, "INV-BUS-0008");
        }
        Money price = event.prices().get(section);
        if (price == null) {
            throw new ValidationException("INV-VAL-0013", section);
        }
        return new SectionSeats(section, price, withHolds(id, eventSeats.findBySection(id, section, clock.instant())));
    }

    /**
     * Tablodan okunan koltuklara Redis'teki tutmaları ekler (ADR-0032): boş görünen koltuklardan Redis'te tutulmuş
     * olanlar {@code HELD}. Tek bir {@code MGET}. Redis'e ulaşılamazsa liste tutmalar olmadan döner: liste Redis'e
     * bağlı değil; tutulmuş bir koltuğu seçen tutarken 409 alır.
     */
    private List<EventSeat> withHolds(EventId id, List<EventSeat> seats) {
        List<SeatId> available = seats.stream()
                .filter(seat -> seat.status() == SeatStatus.AVAILABLE)
                .map(EventSeat::id)
                .toList();
        if (available.isEmpty()) {
            return seats;
        }
        Optional<Set<SeatId>> held = holds.heldAmong(id, available);
        if (held.isEmpty()) {
            LOG.warn("Seat hold store unavailable, listing seats without their holds");
            return seats;
        }
        Set<SeatId> heldSeats = held.get();
        return seats.stream()
                .map(seat -> heldSeats.contains(seat.id())
                        ? new EventSeat(seat.id(), seat.section(), seat.row(), seat.number(), SeatStatus.HELD)
                        : seat)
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
     */
    private Event update(EventId id, ExpectedVersion expected, Requester requester, UnaryOperator<Event> change) {
        Event current = visible(events.findForUpdate(id), id, requester);
        expected.check(current.version());
        return events.update(change.apply(current));
    }

    static Event visible(Optional<Event> found, EventId id, Requester requester) {
        return found.filter(event -> event.isVisibleTo(requester))
                .orElseThrow(() -> new BusinessException(Reason.NOT_FOUND, "INV-BUS-0001", id.value()));
    }
}
