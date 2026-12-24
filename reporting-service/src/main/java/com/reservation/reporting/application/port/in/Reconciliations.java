package com.reservation.reporting.application.port.in;

import com.reservation.reporting.domain.Reconciliation;
import java.time.LocalDate;
import java.util.List;

/** Okuma modelinin günlük mutabakatı (ADR-0087): booking ve payment. */
public interface Reconciliations {

    /**
     * Günü hemen karşılaştırır (yöneticinin elle tetiklemesi): yeniden deneme yok, kilit yok; sonuç metriğe yazılır.
     * Sahibe ulaşılamazsa {@code ApiCallException}.
     */
    List<Reconciliation> reconcile(LocalDate day);

    /**
     * Zamanlanmış tur: dünü (UTC) karşılaştırır, günün kilidini alan kopyada. Uyuşmayan kaynak bir kez daha, bir süre
     * sonra karşılaştırılır (o an yolda olan olaylar geçici fark yapar). Sahibe ulaşılamayan kaynak atlanır, metriğe
     * yazılır; tur düşmez.
     */
    void reconcileYesterday();
}
