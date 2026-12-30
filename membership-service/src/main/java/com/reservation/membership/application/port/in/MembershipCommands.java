package com.reservation.membership.application.port.in;

import com.reservation.membership.domain.Contact;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.PlanId;
import java.util.UUID;

/**
 * Giriş portu: müşterinin üyeliği (ADR-0104). Var olan üyeliğe dokunan komutlar üyelik yoksa ya da başkasınınsa 404
 * ({@code MBR-BUS-0007}) verir.
 */
public interface MembershipCommands {

    /**
     * Planın müşterinin gördüğü sürümüne üye eder ve ücretini ister; sonuç olayla gelir. Plan yoksa 404
     * ({@code MBR-BUS-0001}); kapalıysa ({@code MBR-BUS-0004}), sürüm yürürlükte değilse ({@code MBR-BUS-0005}) ya da
     * müşterinin bu sağlayıcıda açık bir üyeliği varsa ({@code MBR-BUS-0006}) 409.
     */
    Membership subscribe(PlanId plan, int planVersion, String paymentMethod, UUID customerId, Contact contact);

    /** Alınamayan ücreti (ilk ya da yenileme) yeniden dener; ücret beklenmiyorsa ya da sürüyorsa 409 ({@code MBR-BUS-0008}). */
    Membership retryPayment(MembershipId id, String paymentMethod, UUID customerId);

    /** İptal eder: etkin üyelik dönem sonuna kadar sürer. Ödeme sürerken ya da kapanmışsa 409 ({@code MBR-BUS-0009}). */
    Membership cancel(MembershipId id, UUID customerId);
}
