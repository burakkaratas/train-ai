package com.reservation.membership.application.port.in;

/** Giriş portu: istenmiş silmeleri yürüten saat (ADR-0108). */
public interface AccountDeletions {

    /**
     * Bekleyen istekler: açık üyelikler biter, sonra Keycloak kullanıcısı silinir. Ücretinin sonucu beklenen üyelik varsa
     * ya da Keycloak'a ulaşılamazsa istek sonra yeniden denenir.
     *
     * @return tamamlanan silme sayısı
     */
    int processDue();
}
