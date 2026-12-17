package com.ticketing.event.application.port.out;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.EventSeat;
import com.ticketing.event.domain.SectionCode;
import java.util.List;

/**
 * Çıkış portu: etkinliklerin koltukları (ADR-0031). Etkinlik aggregate'inden ayrı: bir etkinliğin 20.000 koltuğu her
 * komutta yüklenmez.
 */
public interface EventSeatRepository {

    /**
     * Etkinliğin koltuklarını salonunun düzeninden oluşturur, hepsi {@code AVAILABLE}. Tek bir SQL cümlesi
     * ({@code INSERT ... SELECT}): koltuk sayısı kadar cümle değil. Kaç koltuk oluştuğunu döner.
     */
    int createFor(Event event);

    /** Bir bölümün koltukları, sıra ve numara sırasıyla. */
    List<EventSeat> findBySection(EventId event, SectionCode section);
}
