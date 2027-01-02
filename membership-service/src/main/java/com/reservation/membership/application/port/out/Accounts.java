package com.reservation.membership.application.port.out;

import com.reservation.membership.domain.Account;
import java.util.Optional;
import java.util.UUID;

/** Çıkış portu: kullanıcıların tutulduğu yer, Keycloak (ADR-0108). */
public interface Accounts {

    /** Kullanıcı yoksa boş. */
    Optional<Account> find(UUID customerId);

    /** Kullanıcıyı siler; zaten yoksa da başarılıdır. */
    void delete(UUID customerId);
}
