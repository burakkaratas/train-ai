package com.reservation.platform.security;

import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Bir use case'in yerine: {@code @Transactional} metot satır kilidini alamaz (ADR-0028). Platformun advisor'ı
 * transaction sınırında hatayı açık tipe çevirir (ADR-0053); controller ve handler Spring'in tipini görmez.
 */
@Component
class LockedRows {

    @Transactional
    public String lock() {
        throw new CannotAcquireLockException("could not obtain lock on row in relation \"event\"");
    }
}
