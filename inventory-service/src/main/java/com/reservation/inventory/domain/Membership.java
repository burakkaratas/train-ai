package com.reservation.inventory.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Üyeliğin inventory'deki kopyası (ADR-0101, ADR-0105); sahibi membership-service.
 *
 * <p><b>Süre saatle karşılaştırılır.</b> Bitiş için olay beklenmez: olay gecikse ya da hiç gelmese de {@code validUntil}
 * geçince avantaj biter.
 *
 * @param version sahibindeki sürüm; kopya yalnızca daha yenisiyle güncellenir
 * @param validUntil avantajların bittiği an, hariç
 */
public record Membership(
        UUID id, UUID customerId, ProviderId providerId, long version, MemberBenefits benefits, Instant validUntil) {

    public Membership {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(providerId, "providerId");
        Objects.requireNonNull(benefits, "benefits");
        Objects.requireNonNull(validUntil, "validUntil");
    }

    /** Bu anda geçerli avantajlar; süresi dolduysa {@link MemberBenefits#NONE}. */
    public MemberBenefits benefitsAt(Instant now) {
        return validUntil.isAfter(now) ? benefits : MemberBenefits.NONE;
    }
}
