package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SeatHold;
import com.reservation.inventory.domain.SeatId;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/**
 * Çıkış portu: koltuk tutmalarının asıl deposu, Redis (ADR-0032). Tutma birkaç dakikalıktır; veritabanına yazılmaz.
 *
 * <p><b>Depoya ulaşılamazsa</b> metotlar exception fırlatmaz, bunu sonuçla söyler ({@link Unavailable}, boş
 * {@code Optional}): use case o zaman veritabanına düşer. Exception olsaydı uygulama katmanı Redis'in exception
 * türlerini bilmek zorunda kalırdı; projede yalnızca platformun dört exception türü fırlatılır (ADR-0016).
 */
public interface SeatHoldStore {

    /**
     * Koltukların hepsini tutar ya da hiçbirini. Tek bir atomik adım: iki istek aynı koltuğu aynı anda isterse yalnızca
     * biri alır.
     */
    HoldAttempt hold(SeatHold hold);

    /** Tutma. Süresi dolduysa ya da hiç yoksa {@link Missing}. */
    Lookup find(EventId event, HoldId id);

    /**
     * Tutmayı bırakır: koltuklar hemen yeniden tutulabilir. Depoya ulaşılamazsa bir şey yapmaz; tutma süresi dolunca
     * kendiliğinden kalkar.
     */
    void release(SeatHold hold);

    /**
     * Verilen koltuklardan şu an tutulmuş olanlar. Boş {@code Optional}: depoya ulaşılamadı, hangilerinin tutulduğu
     * bilinmiyor.
     */
    Optional<Set<SeatId>> heldAmong(EventId event, Collection<SeatId> seats);

    /** {@link #hold}'un sonucu. */
    sealed interface HoldAttempt {}

    /** Koltukların hepsi tutuldu. */
    record Held() implements HoldAttempt {}

    /** Hiçbiri tutulmadı: bunlar başkasınca tutulmuş. */
    record Taken(Set<SeatId> seats) implements HoldAttempt {

        public Taken {
            seats = Set.copyOf(seats);
        }
    }

    /** {@link #find}'ın sonucu. */
    sealed interface Lookup {}

    record Found(SeatHold hold) implements Lookup {}

    record Missing() implements Lookup {}

    /** Depoya ulaşılamadı; ne tutuldu ne bulundu. */
    record Unavailable() implements HoldAttempt, Lookup {}
}
