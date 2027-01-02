package com.reservation.membership.application.port.in;

import java.util.Set;
import java.util.UUID;

/** Giriş portu: müşterinin hesabını silmesi (ADR-0108). */
public interface AccountCommands {

    /**
     * Silme isteğini kaydeder; silmeyi {@link AccountDeletions#processDue} yapar. Tekrarı bir şey değiştirmez. Sağlayıcı ve
     * yönetici kendi hesabını silemez, 409 ({@code MBR-BUS-0010}): etkinliklerinde başkalarının rezervasyonları var.
     */
    void requestDeletion(UUID customerId, Set<String> roles);
}
