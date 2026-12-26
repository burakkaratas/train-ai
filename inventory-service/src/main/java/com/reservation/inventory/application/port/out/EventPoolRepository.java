package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Pool;
import com.reservation.inventory.domain.QuantityHold;
import com.reservation.inventory.domain.QuantitySale;
import com.reservation.inventory.domain.SectionCode;
import java.time.Instant;
import java.util.Optional;

/**
 * Çıkış portu: etkinliklerin ayakta bölüm havuzları ve Redis'e ulaşılamazken yazılan adet tutmaları (ADR-0040).
 */
public interface EventPoolRepository {

    /**
     * Etkinliğin havuzlarını kaynağının ayakta bölümlerinden oluşturur, satılan 0. Yayınlamayla aynı işlemde
     * ({@code MANDATORY}). Kaç havuz oluştuğunu döner.
     */
    int createFor(Event event);

    /** Etkinlikte bu bölümün havuzu, {@code now} anına göre. Bölüm ayakta değilse ya da yoksa boş. */
    Optional<Pool> find(EventId event, SectionCode section, Instant now);

    /**
     * Redis kapalıyken tutma: havuzun satırı kilitlenir ({@code FOR UPDATE}), boş yer sayılır, yetiyorsa tutma yazılır.
     * Kendi işleminde (ADR-0033: Redis beklenirken bağlantı tutulmaz). Aynı havuza aynı anda gelen yazmalar kilitte
     * sıraya girer.
     *
     * @return yazmadan önceki boş yer; {@code hold.quantity()}'den azsa tutma yazılmamıştır
     */
    int holdInDatabase(QuantityHold hold, Instant now);

    /** Tabloda süresi dolmamış tutma. */
    Optional<QuantityHold> findHeldInDatabase(EventId event, SectionCode section, HoldId id, Instant now);

    /** Tablodaki tutmayı siler. */
    void releaseInDatabase(HoldId id);

    /** Süresi geçmiş tablo tutmalarını siler; silinen sayı. */
    int purgeExpiredHolds(Instant now);

    /**
     * Satış (ADR-0042), kendi işleminde. Havuzun satırı kilitlenir ({@link #holdInDatabase} gibi), tablodaki öbür
     * geçerli tutmalar sayılır; satılan + öbür tutmalar + adet kapasiteyi aşmıyorsa satış satırı yazılır, satılan
     * artar, bu tutmanın tablo satırı (varsa) silinir. Aşıyorsa hiçbir şey yazılmaz ({@link SaleOutcome#LOST}): Redis
     * ile tablo birbirini görmediği anda (ağ bölünmesi) iki yere tutulmuş yerler kapasiteyi aşamaz.
     */
    SaleOutcome sell(QuantitySale sale, Instant now);

    /** Bu tutmanın adet satışı; yoksa ya da tutma başka türdense boş. */
    Optional<QuantitySale> findSale(HoldId id);

    /**
     * Satışın geri alınması (ADR-0094), kendi işleminde: satış satırı geri alındı diye işaretlenir, havuzun satılanı
     * adet kadar düşer. Satış zaten geri alınmışsa bir şey yazmaz ve {@code false} döner.
     */
    boolean releaseSale(QuantitySale sale, Instant now);
}
