package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.Event;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.ProviderId;
import com.reservation.inventory.domain.Requester;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Çıkış portu: etkinliklerin saklanması. Uygulama sadece bu arayüzü bilir; gerçekleştirimi giden bir adapter'dadır:
 * PostgreSQL (JPA, {@code adapter.out.persistence}, ADR-0024).
 *
 * <p>Ekleme ve güncelleme ayrı metotlardır: tek bir {@code save}, kimliği önceden atanmış (UUID v7) bir etkinliğin yeni
 * mi yoksa var olan mı olduğunu bilemez. JPA'da bunu öğrenmenin bedeli her eklemeden önce bir {@code SELECT}'tir.
 * Uygulama ise farkı zaten bilir: {@code create} ekler, diğer komutlar günceller.
 */
public interface EventRepository {

    /** Yeni bir etkinlik ekler. Aynı kimlikle ikinci kez eklemek bir programlama hatasıdır. */
    void add(Event event);

    /**
     * Var olan bir etkinliğin yeni hâlini yazar ve saklanan hâli, yeni sürümüyle döner (ADR-0028). Etkinlik aynı işlem
     * (transaction) içinde {@link #findForUpdate} ile okunmuş olmalıdır: kilitle ve oku, domain komutunu uygula, yaz.
     * Hiçbir alan değişmediyse yazılmaz, sürüm de artmaz.
     */
    Event update(Event event);

    /** Sorgular için: kilit yok. */
    Optional<Event> findById(EventId id);

    /**
     * Komutlar için: satırı işlem bitene kadar kilitler (ADR-0028, {@code SELECT ... FOR NO KEY UPDATE}). Aynı
     * etkinliği değiştiren ikinci işlem burada bekler, ilki bitince güncel hâli okur. Kilit en çok 5 saniye beklenir,
     * sonra {@code ConcurrencyFailureException} (409).
     */
    Optional<Event> findForUpdate(EventId id);

    /**
     * {@code after}'dan büyük kimlikli, {@code viewer}'ın görebildiği en fazla {@code limit} etkinlik, kimliğe göre artan
     * sırada. Görünürlük filtresi depoda uygulanır, sayfalamadan önce: aksi hâlde başkasının taslakları sayfayı
     * boşaltırdı. SQL karşılığı: {@code WHERE id > :after AND (status <> 'DRAFT' OR provider_id = :me)}.
     */
    List<Event> findAfter(@Nullable EventId after, int limit, Requester viewer);

    /**
     * {@code owner}'ın {@code before}'dan küçük kimlikli en fazla {@code limit} etkinliği, her durumda, kimliğe göre azalan
     * sırada (yeniden eskiye; ADR-0098).
     */
    List<Event> findOwnedBefore(@Nullable EventId before, int limit, ProviderId owner);
}
