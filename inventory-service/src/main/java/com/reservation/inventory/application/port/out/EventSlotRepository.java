package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.EventSlot;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotHold;
import com.reservation.inventory.domain.SlotId;
import com.reservation.inventory.domain.SlotSale;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * Çıkış portu: etkinliklerin slotları (ADR-0031). Etkinlik aggregate'inden ayrı: bir etkinliğin 20.000 slotu her
 * komutta yüklenmez.
 *
 * <p>Okunan slotun durumu {@code now} anına göredir: tabloda süresi dolmamış bir tutması olan slot {@code HELD}
 * döner (ADR-0032). Redis'teki tutmalar burada görünmez; onlar {@link SlotHoldStore}'da.
 */
public interface EventSlotRepository {

    /**
     * Etkinliğin slotlarını kaynağının düzeninden oluşturur, hepsi {@code AVAILABLE}. Tek bir SQL cümlesi
     * ({@code INSERT ... SELECT}): slot sayısı kadar cümle değil. Kaç slot oluştuğunu döner.
     */
    int createFor(Event event);

    /** Bir bölümün slotları, sıra ve numara sırasıyla. */
    List<EventSlot> findBySection(EventId event, SectionCode section, Instant now);

    /** Etkinliğin verilen slotları; etkinlikte olmayan kimlik sonuçta yoktur. Sıra belirsiz. */
    List<EventSlot> findByIds(EventId event, Collection<SlotId> slots, Instant now);

    /**
     * Redis kapalıyken tutma (ADR-0032): slotların hepsi {@code AVAILABLE} ve tabloda geçerli bir tutması yoksa
     * hepsine tutmayı yazar. Tek bir koşullu {@code UPDATE}, kendi işleminde; koşulu tutan satır sayısı slot sayısına
     * eşitse {@code true}. Hepsi ya da hiçbiri: {@code false} ise yazılan satırlar geri alınmıştır (ADR-0033: çağıranın
     * işlemi yok, Redis beklenirken veritabanı bağlantısı tutulmaz).
     */
    boolean holdInDatabase(SlotHold hold, Instant now);

    /** Tabloda süresi dolmamış tutma. */
    Optional<SlotHold> findHeldInDatabase(EventId event, HoldId id, Instant now);

    /** Tablodaki tutmayı kaldırır. Kaç slotun bırakıldığını döner. */
    int releaseInDatabase(EventId event, HoldId id);

    /**
     * Satış (ADR-0042), kendi işleminde: satış satırı yazılır, slotlar {@code SOLD} olur. Slotlardan biri satılmışsa ya
     * da tabloda başka birinin geçerli tutması varsa hiçbiri satılmaz ({@link SaleOutcome#LOST}). Bu tutmanın kendi
     * tablo tutması (Redis kapalıyken yazılmış) satışla kalkar.
     */
    SaleOutcome sell(SlotSale sale, Instant now);

    /** Bu tutmanın slot satışı; yoksa ya da tutma başka türdense boş. Slotlar sıra ve numara sırasıyla. */
    Optional<SlotSale> findSale(HoldId id);

    /**
     * Satışın geri alınması (ADR-0094), kendi işleminde: satış satırı geri alındı diye işaretlenir, slotlar yeniden
     * {@code AVAILABLE} olur. Satış zaten geri alınmışsa bir şey yazmaz ve {@code false} döner.
     */
    boolean releaseSale(SlotSale sale, Instant now);
}
