package com.reservation.inventory.application.port.in;

/**
 * Giriş portu: süresi geçen tutmaların temizliği (ADR-0037). Zamanlanmış iş çağırır; temizlik olmasa da kural bozulmaz
 * (yazan her işlem kesişen süresi geçmiş tutmayı önce siler, okuyan göstermez), yalnızca tablo şişer.
 */
public interface ExpiredHolds {

    /** Süresi geçmiş tutmaları siler; silinen sayı. Aynı anda birkaç kopyada çalışsa da sonuç aynı. */
    int purge();
}
