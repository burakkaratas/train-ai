package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/**
 * Çıkış portu: slot tutmalarının asıl deposu, Redis (ADR-0032). Tutma birkaç dakikalıktır; veritabanına yazılmaz.
 *
 * <p><b>Depoya ulaşılamazsa</b> metotlar exception fırlatmaz, bunu sonuçla söyler ({@link Unavailable}, boş
 * {@code Optional}): use case o zaman veritabanına düşer. Exception olsaydı uygulama katmanı Redis'in exception
 * türlerini bilmek zorunda kalırdı; projede yalnızca platformun dört exception türü fırlatılır (ADR-0016).
 */
public interface SlotHoldStore {

    /**
     * Slotların hepsini tutar ya da hiçbirini. Tek bir atomik adım: iki istek aynı slotu aynı anda isterse yalnızca
     * biri alır.
     */
    HoldAttempt hold(SlotHold hold);

    /** Tutma. Süresi dolduysa ya da hiç yoksa {@link Missing}. */
    Lookup find(EventId event, HoldId id);

    /**
     * Tutmayı bırakır: slotlar hemen yeniden tutulabilir. Depoya ulaşılamazsa bir şey yapmaz; tutma süresi dolunca
     * kendiliğinden kalkar.
     */
    void release(SlotHold hold);

    /**
     * Etkinliğin bütün slot tutmalarını siler (iptal, ADR-0043). Depoya ulaşılamazsa bir şey yapmaz; tutmalar süreleri
     * dolunca kendiliğinden kalkar.
     */
    void releaseAll(EventId event);

    /**
     * Verilen slotlardan şu an tutulmuş olanlar. Boş {@code Optional}: depoya ulaşılamadı, hangilerinin tutulduğu
     * bilinmiyor.
     */
    Optional<Set<SlotId>> heldAmong(EventId event, Collection<SlotId> slots);

    /** {@link #hold}'un sonucu. */
    sealed interface HoldAttempt {}

    /** Slotların hepsi tutuldu. */
    record Held() implements HoldAttempt {}

    /** Hiçbiri tutulmadı: bunlar başkasınca tutulmuş. */
    record Taken(Set<SlotId> slots) implements HoldAttempt {

        public Taken {
            slots = Set.copyOf(slots);
        }
    }

    /** {@link #find}'ın sonucu. */
    sealed interface Lookup {}

    record Found(SlotHold hold) implements Lookup {}

    record Missing() implements Lookup {}

    /** Depoya ulaşılamadı; ne tutuldu ne bulundu. */
    record Unavailable() implements HoldAttempt, Lookup {}
}
