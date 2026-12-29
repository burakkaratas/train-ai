package com.reservation.membership.domain;

import com.reservation.platform.error.ValidationException;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Bir plan sürümünün koşulları: ne ödenir, ne kadar sürer, ne kazandırır (ADR-0101). Yayınlandıktan sonra değişmez;
 * değişiklik yeni bir sürümdür ({@link Plan#publish}).
 *
 * @param price dönemlik ücret
 * @param periodMonths dönemin süresi, ay
 * @param discountPercent rezervasyon tutarından indirim, yüzde. 100 yok: sıfır tutarın ödemesi yok
 * @param earlyAccessHours genel satıştan kaç saat önce alabildiği; 0 ayrıcalık yok
 * @param maxOpenHolds müşterinin bu sağlayıcıda aynı anda açık tutabileceği tutma; yoksa sistemin taban sınırı
 */
public record PlanTerms(
        Money price,
        int periodMonths,
        int discountPercent,
        int earlyAccessHours,
        @Nullable Integer maxOpenHolds) {

    public static final int MIN_PERIOD_MONTHS = 1;
    public static final int MAX_PERIOD_MONTHS = 12;
    public static final int MAX_DISCOUNT_PERCENT = 99;
    public static final int MAX_EARLY_ACCESS_HOURS = 720;
    public static final int MIN_OPEN_HOLDS = 1;
    public static final int MAX_OPEN_HOLDS = 100;

    public PlanTerms {
        Objects.requireNonNull(price, "price");
        requireBetween("MBR-VAL-0003", periodMonths, MIN_PERIOD_MONTHS, MAX_PERIOD_MONTHS);
        requireBetween("MBR-VAL-0004", discountPercent, 0, MAX_DISCOUNT_PERCENT);
        requireBetween("MBR-VAL-0005", earlyAccessHours, 0, MAX_EARLY_ACCESS_HOURS);
        if (maxOpenHolds != null) {
            requireBetween("MBR-VAL-0006", maxOpenHolds, MIN_OPEN_HOLDS, MAX_OPEN_HOLDS);
        }
    }

    private static void requireBetween(String code, int value, int min, int max) {
        if (value < min || value > max) {
            throw new ValidationException(code, value, min, max);
        }
    }
}
