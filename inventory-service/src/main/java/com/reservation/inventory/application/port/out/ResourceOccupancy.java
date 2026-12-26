package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.RangeHold;
import com.reservation.inventory.domain.RangeSale;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Çıkış portu: kaynakların dolu aralıkları (ADR-0036, ADR-0037). "Aynı kaynakta iki aralık kesişmez" kuralı birden çok
 * satıra bakar; tek bir aggregate onu koruyamaz. Kuralı veritabanı korur ({@code EXCLUDE USING gist}): aynı anda gelen
 * iki işlemde de biri kazanır. Etkinlikler ve doğrudan tutmalar aynı kuralın içinde.
 *
 * <p>Süresi geçen tutma kuralı bilmez: kısıt {@code now()} kullanamaz. Bu yüzden yazan her metot önce aynı kaynakta
 * yeni aralıkla kesişen, süresi geçmiş tutmaları siler; okuyanlar onları göstermez.
 */
public interface ResourceOccupancy {

    /**
     * Etkinlik için kaynağın {@code range} aralığını kaplar. Kesişen bir aralık varsa hiçbir şey yazmaz ve {@code false}
     * döner; işlem bozulmaz, use case 409 fırlatır ve işlemi geri alır. Kesişen aralığı yazan başka bir işlem henüz
     * bitmediyse bekler: o işlem onaylanırsa {@code false}, geri alınırsa {@code true}.
     *
     * <p>Çağıranın işleminde çalışır (etkinliğin durumu ile doluluğu birlikte yazılır ya da hiçbiri).
     */
    boolean occupy(ResourceId resource, EventId event, TimeRange range, Instant now);

    /** Etkinliğin kapladığı aralığı bırakır (iptal, erteleme). Kaplamıyorsa bir şey yapmaz. */
    void release(EventId event);

    /**
     * Doğrudan tutma: kaynağın {@code occupied} aralığını (kiralama ve hazırlık süresi) tutma için kaplar.
     * {@link #occupy} gibi: kesişme varsa {@code false}. Çağıranın işleminde çalışır.
     */
    boolean hold(RangeHold hold, TimeRange occupied, Instant now);

    /** Süresi geçmemiş tutma; yoksa, süresi geçtiyse ya da başka kaynağınsa boş. */
    Optional<RangeHold> findHold(ResourceId resource, HoldId id, Instant now);

    /** Tutmayı bırakır; aralık hemen yeniden tutulabilir. */
    void releaseHold(HoldId id);

    /** Süresi geçmiş bütün tutmaları siler; silinen satır sayısı. Kendi işleminde. */
    int purgeExpiredHolds(Instant now);

    /**
     * Kaynağın bütün açık tutmalarını siler (kapatma, ADR-0094): süresi olan satırlar. Satılmış aralıklar (süresiz) ve
     * etkinlikler kalır. Çağıranın işleminde; silinen satır sayısı.
     */
    int releaseHoldsOf(ResourceId resource);

    /** Kaynağın {@code window} ile kesişen dolu aralıkları (süresi geçen tutmalar hariç), başlangıca göre sıralı. */
    List<Occupation> within(ResourceId resource, TimeRange window, Instant now);

    /**
     * Satış (ADR-0042), kendi işleminde: satış satırı yazılır, tutmanın satırı kalır ama süresi kalkar; aralık artık
     * süresi olmayan bir doluluktur. Tutmanın süresi bu arada dolduysa ({@link #purgeExpiredHolds} silmiş olabilir)
     * hiçbir şey yazılmaz ({@link SaleOutcome#LOST}).
     */
    SaleOutcome sell(RangeSale sale, Instant now);

    /** Bu tutmanın aralık satışı; yoksa ya da tutma başka türdense boş. */
    Optional<RangeSale> findSale(HoldId id);

    /**
     * Satışın geri alınması (ADR-0094), kendi işleminde: satış satırı geri alındı diye işaretlenir, doluluk satırı
     * silinir; aralık yeniden tutulabilir. Satış zaten geri alınmışsa bir şey yazmaz ve {@code false} döner.
     */
    boolean releaseSale(RangeSale sale, Instant now);
}
