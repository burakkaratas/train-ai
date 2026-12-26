package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import java.util.Optional;

/** Çıkış portu: kaynakların saklanması. Kaynak değişmez: tek güncelleme kapatılması (ADR-0094). */
public interface ResourceRepository {

    void add(Resource resource);

    Optional<Resource> findById(ResourceId id);

    /**
     * Kapatılan kaynağın kapanış anını yazar. Kaynak bu arada başka bir istekle kapandıysa yazmaz ve {@code false} döner.
     */
    boolean close(Resource closed);
}
