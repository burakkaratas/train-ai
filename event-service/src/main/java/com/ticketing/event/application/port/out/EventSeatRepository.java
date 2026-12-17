package com.ticketing.event.application.port.out;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventSeat;
import com.ticketing.event.domain.HoldId;
import com.ticketing.event.domain.SeatHold;
import com.ticketing.event.domain.SeatId;
import com.ticketing.event.domain.SectionCode;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Çıkış portu: etkinliklerin koltukları (ADR-0031). Etkinlik aggregate'inden ayrı: bir etkinliğin 20.000 koltuğu her
 * komutta yüklenmez.
 *
 * <p>Okunan koltuğun durumu {@code now} anına göredir: tabloda süresi dolmamış bir tutması olan koltuk {@code HELD}
 * döner (ADR-0032). Redis'teki tutmalar burada görünmez; onlar {@link SeatHoldStore}'da.
 */
public interface EventSeatRepository {

    /**
     * Etkinliğin koltuklarını salonunun düzeninden oluşturur, hepsi {@code AVAILABLE}. Tek bir SQL cümlesi
     * ({@code INSERT ... SELECT}): koltuk sayısı kadar cümle değil. Kaç koltuk oluştuğunu döner.
     */
    int createFor(Event event);

    /** Bir bölümün koltukları, sıra ve numara sırasıyla. */
    List<EventSeat> findBySection(EventId event, SectionCode section, Instant now);

    /** Etkinliğin verilen koltukları; etkinlikte olmayan kimlik sonuçta yoktur. Sıra belirsiz. */
    List<EventSeat> findByIds(EventId event, Collection<SeatId> seats, Instant now);

    /**
     * Redis kapalıyken tutma (ADR-0032): koltukların hepsi {@code AVAILABLE} ve tabloda geçerli bir tutması yoksa
     * hepsine tutmayı yazar. Tek bir koşullu {@code UPDATE}, kendi işleminde; koşulu tutan satır sayısı koltuk sayısına
     * eşitse {@code true}. Hepsi ya da hiçbiri: {@code false} ise yazılan satırlar geri alınmıştır (ADR-0033: çağıranın
     * işlemi yok, Redis beklenirken veritabanı bağlantısı tutulmaz).
     */
    boolean holdInDatabase(SeatHold hold, Instant now);

    /** Tabloda süresi dolmamış tutma. */
    Optional<SeatHold> findHeldInDatabase(EventId event, HoldId id, Instant now);

    /** Tablodaki tutmayı kaldırır. Kaç koltuğun bırakıldığını döner. */
    int releaseInDatabase(EventId event, HoldId id);
}
