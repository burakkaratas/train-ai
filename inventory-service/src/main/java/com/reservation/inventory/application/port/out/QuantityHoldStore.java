package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.SectionCode;
import java.util.OptionalInt;

/**
 * Çıkış portu: adet tutmalarının asıl deposu, Redis (ADR-0040). {@link SlotHoldStore} gibi: depoya ulaşılamazsa
 * exception değil sonuç döner ({@link Unavailable}, boş {@code OptionalInt}); use case o zaman veritabanına düşer.
 */
public interface QuantityHoldStore {

    /**
     * Havuzdan {@code hold.quantity()} yer tutar ya da hiç tutmaz. Tek bir atomik adım: süresi geçen tutmalar düşülür,
     * sonra "şu an tutulan + istenen ≤ {@code limit}" denetlenir. Aynı anda gelen istekler sırayla değerlendirilir.
     *
     * @param limit Redis'in tutabileceği en çok yer: kapasite − satılan − tablodaki tutmalar
     *     ({@link com.reservation.inventory.domain.Pool#availableOutsideRedis})
     */
    HoldAttempt hold(QuantityHold hold, int limit);

    /** Tutma. Süresi dolduysa ya da hiç yoksa {@link Missing}. */
    Lookup find(EventId event, SectionCode section, HoldId id);

    /**
     * Tutmayı bırakır: yerleri hemen yeniden tutulabilir. Süresi dolmuş tutma ikinci kez düşülmez. Depoya ulaşılamazsa
     * bir şey yapmaz; tutma süresi dolunca kendiliğinden kalkar.
     */
    void release(QuantityHold hold);

    /**
     * Etkinliğin bütün bölümlerindeki adet tutmalarını ve sayaçlarını siler (iptal, ADR-0043). Depoya ulaşılamazsa bir
     * şey yapmaz; tutmalar süreleri dolunca kendiliğinden kalkar.
     */
    void releaseAll(EventId event);

    /** Bölümde şu an Redis'te tutulan yer sayısı. Boş: depoya ulaşılamadı. */
    OptionalInt held(EventId event, SectionCode section);

    /** {@link #hold}'un sonucu. */
    sealed interface HoldAttempt {}

    record Held() implements HoldAttempt {}

    /** Tutulmadı: istenenden az boş yer var. */
    record Full(int available) implements HoldAttempt {}

    /** {@link #find}'ın sonucu. */
    sealed interface Lookup {}

    record Found(QuantityHold hold) implements Lookup {}

    record Missing() implements Lookup {}

    /** Depoya ulaşılamadı; ne tutuldu ne bulundu. */
    record Unavailable() implements HoldAttempt, Lookup {}
}
