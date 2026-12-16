package com.ticketing.event.application.port.out;

import com.ticketing.event.domain.Event;
import com.ticketing.event.domain.EventId;
import com.ticketing.event.domain.Requester;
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
     * Var olan bir etkinliğin yeni hâlini yazar. Etkinlik aynı işlem (transaction) içinde {@link #findById} ile
     * okunmuş olmalıdır: oku, domain komutunu uygula, yaz.
     */
    void update(Event event);

    Optional<Event> findById(EventId id);

    /**
     * {@code after}'dan büyük kimlikli, {@code viewer}'ın görebildiği en fazla {@code limit} etkinlik, kimliğe göre artan
     * sırada. Görünürlük filtresi depoda uygulanır, sayfalamadan önce: aksi hâlde başkasının taslakları sayfayı
     * boşaltırdı. SQL karşılığı: {@code WHERE id > :after AND (status <> 'DRAFT' OR organizer_id = :me)}.
     */
    List<Event> findAfter(@Nullable EventId after, int limit, Requester viewer);
}
