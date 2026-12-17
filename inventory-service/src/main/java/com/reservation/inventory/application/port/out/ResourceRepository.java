package com.reservation.inventory.application.port.out;

import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import java.util.Optional;

/** Çıkış portu: kaynakların saklanması. Kaynak değişmez: güncelleme yok. */
public interface ResourceRepository {

    void add(Resource resource);

    Optional<Resource> findById(ResourceId id);
}
