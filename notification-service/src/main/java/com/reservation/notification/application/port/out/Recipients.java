package com.reservation.notification.application.port.out;

import com.reservation.notification.domain.Recipient;
import java.util.Optional;
import java.util.UUID;

/** Çıkış portu: müşterinin adresi ve dili, kimlik sağlayıcıdan (ADR-0108). */
public interface Recipients {

    /**
     * Müşterinin güncel adresi. Hesabı silinmişse ya da adresi yoksa boş; kimlik sağlayıcıya ulaşılamazsa hata fırlatır
     * (silinmiş hesapla karışmaz).
     */
    Optional<Recipient> find(UUID customerId);
}
