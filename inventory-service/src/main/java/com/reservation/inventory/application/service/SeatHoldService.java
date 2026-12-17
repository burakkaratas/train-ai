package com.reservation.inventory.application.service;

import com.reservation.inventory.application.port.in.SeatHoldCommands;
import com.reservation.inventory.application.port.out.EventRepository;
import com.reservation.inventory.application.port.out.EventSeatRepository;
import com.reservation.inventory.application.port.out.SeatHoldStore;
import com.reservation.inventory.application.port.out.SeatHoldStore.Found;
import com.reservation.inventory.application.port.out.SeatHoldStore.Held;
import com.reservation.inventory.application.port.out.SeatHoldStore.Missing;
import com.reservation.inventory.application.port.out.SeatHoldStore.Taken;
import com.reservation.inventory.application.port.out.SeatHoldStore.Unavailable;
import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSeat;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import com.reservation.inventory.domain.SeatStatus;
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
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * Koltuk tutma use case'leri (ADR-0032). Asıl depo Redis ({@link SeatHoldStore}); Redis'e ulaşılamazsa tutma
 * veritabanına yazılır ({@link EventSeatRepository#holdInDatabase}).
 *
 * <p><b>Neden iki yer?</b> Tutma birkaç dakikalık, çok yazılan bir kayıttır: 500 kişi aynı koltuğa basar. Redis bunu
 * veritabanını yormadan, tek bir atomik adımda yapar. Redis kapalıyken satış durmasın diye tablo yedek: aynı kural,
 * daha yavaş.
 *
 * <p><b>İki yerin bedeli.</b> Redis'teki bir tutmayı tablo görmez. Redis'e bir kopya ulaşıp öbürü ulaşamazsa (ağ
 * bölünmesi) aynı koltuk iki yerde tutulabilir. Çift satış yine olmaz: satış (step-05) koltuk satırını kilitleyip
 * {@code AVAILABLE}'dan {@code SOLD}'a geçirir; ikinci satış satırı {@code SOLD} bulur.
 *
 * <p><b>İşlem yok (ADR-0033).</b> Redis beklenirken veritabanı bağlantısı tutulmaz. Sınıf düzeyinde {@code @Transactional}
 * varken Redis kapalıyken her tutma 1 saniyelik komut süresini bağlantıyı elinde tutarak bekliyordu: havuzun bütün
 * bağlantıları park etti, servisin veritabanına giden her isteği takıldı (yük testinde Redis'e giden istek sayısı havuz
 * boyutuna eşitti, 10 da 30 da). Okumalar ve yedek yazma kendi kısa işlemlerinde, depoların içinde.
 */
@Service
// Ayarı burada bağlar: config paketi uygulama katmanına bağımlı olamaz (ArchUnit HEXAGONAL_LAYERS).
@EnableConfigurationProperties(SeatHoldProperties.class)
class SeatHoldService implements SeatHoldCommands {

    private static final Logger LOG = LoggerFactory.getLogger(SeatHoldService.class);

    private final EventRepository events;
    private final EventSeatRepository eventSeats;
    private final SeatHoldStore store;
    private final Clock clock;
    private final Duration ttl;

    SeatHoldService(
            EventRepository events,
            EventSeatRepository eventSeats,
            SeatHoldStore store,
            Clock clock,
            SeatHoldProperties properties) {
        this.events = events;
        this.eventSeats = eventSeats;
        this.store = store;
        this.clock = clock;
        this.ttl = properties.ttl();
    }

    /**
     * Sıra: etkinlik (404, 409), istek (400), koltukların tablodaki durumu (400, 409), sonra Redis. Tablodaki denetim
     * satılmış koltuğu ve Redis kapalıyken tabloya yazılmış tutmayı yakalar; Redis yalnızca kendi tutmalarını bilir.
     */
    @Override
    public SeatHold hold(EventId eventId, List<SeatId> seats, Requester requester) {
        Instant now = clock.instant();
        Event event = EventService.visible(events.findById(eventId), eventId, requester);
        event.requireHoldable(now);
        SeatHold hold = SeatHold.place(HoldId.newId(now.toEpochMilli()), event, requester, seats, now, ttl);
        requireAvailable(hold, eventSeats.findByIds(eventId, hold.seats(), now));
        return switch (store.hold(hold)) {
            case Held held -> hold;
            case Taken taken -> throw taken(taken.seats());
            case Unavailable unavailable -> holdInDatabase(hold, now);
        };
    }

    @Override
    public void release(EventId eventId, HoldId id, Requester requester) {
        Instant now = clock.instant();
        EventService.visible(events.findById(eventId), eventId, requester);
        switch (store.find(eventId, id)) {
            case Found found -> {
                requireReleasable(found.hold(), requester);
                store.release(found.hold());
            }
            case Missing missing -> releaseInDatabase(eventId, id, requester, now, false);
            case Unavailable unavailable -> releaseInDatabase(eventId, id, requester, now, true);
        }
    }

    private SeatHold holdInDatabase(SeatHold hold, Instant now) {
        LOG.warn(
                "Seat hold store unavailable, holding {} seat(s) in the database",
                hold.seats().size());
        if (!eventSeats.holdInDatabase(hold, now)) {
            // Denetimden bu yana biri koltuklardan birini aldı. Depo yazdıklarını geri aldı: hepsi ya da hiçbiri.
            throw taken(hold.seats());
        }
        return hold;
    }

    private void releaseInDatabase(EventId eventId, HoldId id, Requester requester, Instant now, boolean storeDown) {
        Optional<SeatHold> inDatabase = eventSeats.findHeldInDatabase(eventId, id, now);
        if (inDatabase.isEmpty()) {
            if (storeDown) {
                // Tutma Redis'te olabilir; olup olmadığı, kimin olduğu bilinmiyor. "Bırakıldı" demek yalan olurdu.
                throw new SystemException("INV-SYS-0001", null);
            }
            throw notFound(id);
        }
        requireReleasable(inDatabase.get(), requester);
        eventSeats.releaseInDatabase(eventId, id);
    }

    private static void requireAvailable(SeatHold hold, List<EventSeat> found) {
        Set<SeatId> existing = found.stream().map(EventSeat::id).collect(Collectors.toSet());
        for (SeatId seat : hold.seats()) {
            if (!existing.contains(seat)) {
                throw new ValidationException("INV-VAL-0023", seat);
            }
        }
        List<SeatId> unavailable = found.stream()
                .filter(seat -> seat.status() != SeatStatus.AVAILABLE)
                .map(EventSeat::id)
                .toList();
        if (!unavailable.isEmpty()) {
            throw taken(unavailable);
        }
    }

    private static void requireReleasable(SeatHold hold, Requester requester) {
        if (!hold.isReleasableBy(requester)) {
            throw notFound(hold.id());
        }
    }

    private static BusinessException taken(Collection<SeatId> seats) {
        String ids = seats.stream().map(SeatId::toString).sorted().collect(Collectors.joining(", "));
        return new BusinessException(Reason.CONFLICT, "INV-BUS-0011", ids);
    }

    private static BusinessException notFound(HoldId id) {
        return new BusinessException(Reason.NOT_FOUND, "INV-BUS-0012", id.value());
    }
}
