package com.reservation.inventory.domain;

/**
 * Ayakta bir bölümün bir etkinlikteki havuzu (ADR-0040), veritabanından okunduğu an: kapasite, satılan ve tabloda
 * tutulan (Redis'e ulaşılamazken yazılmış, süresi dolmamış tutmalar). Redis'teki tutmalar burada yok; onlar havuzun
 * hızlı yolunda.
 *
 * @param heldInDatabase tabloda süresi dolmamış tutmaların toplam adedi
 */
public record Pool(SectionCode section, int capacity, int sold, int heldInDatabase) {

    /**
     * Redis'teki tutmalar hariç boş yer: kapasite − satılan − tablodaki tutmalar. Redis bu sınırın içinde kendi
     * tutmalarını sayar.
     */
    public int availableOutsideRedis() {
        return Math.max(0, capacity - sold - heldInDatabase);
    }
}
