package com.reservation.inventory.domain;

import com.reservation.platform.error.ValidationException;
import java.time.Duration;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Müşterinin bir sağlayıcıda şu an geçerli avantajları (ADR-0101, ADR-0105). Üç ayırma türü de aynı avantajı uygular.
 * Üyeliği olmayan ya da süresi dolan müşterininki {@link #NONE}.
 *
 * @param discountPercent tutma fiyatından indirim, yüzde
 * @param earlyAccess genel satıştan ne kadar önce, en uzak tarihten ne kadar ileri tutabildiği
 * @param maxOpenHolds aynı anda açık tutma kotası; {@code null}: taban sınır
 */
public record MemberBenefits(
        int discountPercent, Duration earlyAccess, @Nullable Integer maxOpenHolds) {

    public static final MemberBenefits NONE = new MemberBenefits(0, Duration.ZERO, null);

    public MemberBenefits {
        Objects.requireNonNull(earlyAccess, "earlyAccess");
        if (discountPercent < 0
                || discountPercent > 99
                || earlyAccess.isNegative()
                || (maxOpenHolds != null && maxOpenHolds < 1)) {
            throw new ValidationException("INV-VAL-0034", discountPercent, earlyAccess.toHours());
        }
    }

    /** Açık tutma sınırı: plan tabanı yalnızca yükseltir, düşüremez. */
    public int openHoldLimit(int base) {
        return maxOpenHolds == null ? base : Math.max(base, maxOpenHolds);
    }
}
