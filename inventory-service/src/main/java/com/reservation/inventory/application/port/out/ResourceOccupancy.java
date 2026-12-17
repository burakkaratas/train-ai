package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.inventory.domain.TimeRange;
import java.util.List;

/**
 * Çıkış portu: kaynakların dolu aralıkları (ADR-0036). "Aynı kaynakta iki aralık kesişmez" kuralı birden çok etkinliğe
 * bakar; tek bir aggregate onu koruyamaz. Kuralı veritabanı korur ({@code EXCLUDE USING gist}): aynı anda gelen iki
 * işlemde de biri kazanır.
 */
public interface ResourceOccupancy {

    /**
     * Etkinlik için kaynağın {@code range} aralığını kaplar. Kesişen bir aralık varsa hiçbir şey yazmaz ve {@code false}
     * döner; işlem bozulmaz, use case 409 fırlatır ve işlemi geri alır. Kesişen aralığı yazan başka bir işlem henüz
     * bitmediyse bekler: o işlem onaylanırsa {@code false}, geri alınırsa {@code true}.
     *
     * <p>Çağıranın işleminde çalışır (etkinliğin durumu ile doluluğu birlikte yazılır ya da hiçbiri).
     */
    boolean occupy(ResourceId resource, EventId event, TimeRange range);

    /** Etkinliğin kapladığı aralığı bırakır (iptal, erteleme). Kaplamıyorsa bir şey yapmaz. */
    void release(EventId event);

    /** Kaynağın {@code window} ile kesişen dolu aralıkları, başlangıca göre sıralı. */
    List<Occupation> within(ResourceId resource, TimeRange window);
}
