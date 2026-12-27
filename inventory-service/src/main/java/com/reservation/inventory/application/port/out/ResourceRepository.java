package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Çıkış portu: kaynakların saklanması. Kaynak değişmez: tek güncelleme kapatılması (ADR-0094). */
public interface ResourceRepository {

    void add(Resource resource);

    Optional<Resource> findById(ResourceId id);

    /**
     * Kapatılan kaynağın kapanış anını yazar. Kaynak bu arada başka bir istekle kapandıysa yazmaz ve {@code false} döner.
     */
    boolean close(Resource closed);

    /**
     * {@code after}'dan büyük kimlikli açık (kapatılmamış) kaynaklar, kimliğe göre, en fazla {@code limit} tane (keyset
     * sayfalama, ADR-0011). {@code rentableOnly} ile yalnızca doğrudan kiralanabilenler (kiralama koşulu olanlar).
     * Müşterinin keşfet ekranı için (ADR-0097): kaynaklar gizli değildir, sahibine bakılmaz.
     */
    List<Resource> findOpenAfter(@Nullable ResourceId after, int limit, boolean rentableOnly);

    /**
     * {@code owner}'ın {@code before}'dan küçük kimlikli kaynakları, kapatılmışlar dahil, kimliğe göre azalan sırada
     * (yeniden eskiye; ADR-0098).
     */
    List<Resource> findOwnedBefore(@Nullable ResourceId before, int limit, boolean rentableOnly, ProviderId owner);
}
