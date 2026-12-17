package com.reservation.inventory.application.port.in;

import com.reservation.inventory.domain.Occupation;
import com.reservation.inventory.domain.Resource;
import com.reservation.inventory.domain.ResourceId;
import java.time.Instant;
import java.util.List;

/** Giriş portu: kaynağı okumak. Kaynağı ve programını herkes görür (oturma planı, seanslar). */
public interface ResourceQueries {

    /** En uzun program aralığı (gün). */
    int MAX_SCHEDULE_DAYS = 31;

    /** Yoksa {@code BusinessException(NOT_FOUND, "INV-BUS-0006")} (404). */
    Resource get(ResourceId id);

    /**
     * Kaynağın programı (ADR-0036): {@code [from, to)} ile kesişen yayınlanmış etkinlikler, başlangıca göre. Sinema
     * salonunun günlük seansları, toplantı odasının haftası. Aralık boş ya da {@value #MAX_SCHEDULE_DAYS} günden uzunsa
     * {@code ValidationException("INV-VAL-0026")} (400); kaynak yoksa 404.
     */
    List<Occupation> schedule(ResourceId id, Instant from, Instant to);
}
