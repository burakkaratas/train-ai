package com.reservation.membership.application.port.in;

import com.reservation.membership.domain.Account;
import java.util.UUID;

/** Giriş portu: kullanıcının kendi kişisel verisi (ADR-0108). */
public interface AccountQueries {

    /** Hesap silinmişse 404 ({@code MBR-BUS-0012}): token süresi dolana kadar geçerli kalır. */
    Account get(UUID customerId);
}
