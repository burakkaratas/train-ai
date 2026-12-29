package com.reservation.inventory.domain;

import com.reservation.platform.error.BusinessException;
import com.reservation.platform.error.BusinessException.Reason;
import com.reservation.platform.error.ValidationException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Kaynağın doğrudan kiralanma koşulları (ADR-0037): toplantı odası, stüdyo, kort. Kaynakta yoksa kaynak doğrudan
 * kiralanmaz (yalnızca etkinliklerle kullanılır).
 *
 * <ul>
 *   <li><b>Adım</b> ({@code increment}): kiralamanın birimi; başlangıç ve bitiş adıma hizalı. 5 dakika ile 24 saat arası,
 *       tam dakika, günü tam böler (15, 30, 60, ... dakika): hizalama gece yarısından başlar ve her gün aynıdır.
 *   <li><b>En kısa ve en uzun süre</b>: adımın katı, {@code adım ≤ en kısa ≤ en uzun ≤ }{@value #MAX_DAYS} gün.
 *   <li><b>Ücret</b>: saatlik; kiralamanın fiyatı süre × saatlik ücret, para biriminin kuruşuna yuvarlanır.
 * </ul>
 *
 * <p>Hizalama UTC'ye göre. Tam saat farkıyla çalışan saat dilimlerinde (Türkiye UTC+3) yerel saat de hizalı; yarım
 * saatlik farkta (Hindistan UTC+5:30) 60 dakikalık adım yerelde :30'a düşer. Kaynağın saat dilimi gerekince eklenir.
 */
public record RentalTerms(
        Money hourlyPrice,
        Duration increment,
        Duration minimum,
        Duration maximum,
        @Nullable Duration horizon) {

    /** En uzak rezervasyon tarihinin üst sınırı. */
    public static final int MAX_HORIZON_DAYS = 730;

    /** En uzak tarih sınırı olmayan koşullar. */
    public RentalTerms(Money hourlyPrice, Duration increment, Duration minimum, Duration maximum) {
        this(hourlyPrice, increment, minimum, maximum, null);
    }

    public static final Duration MIN_INCREMENT = Duration.ofMinutes(5);
    public static final int MAX_DAYS = 31;
    public static final Duration MAX_DURATION = Duration.ofDays(MAX_DAYS);

    private static final long MINUTES_PER_DAY = Duration.ofDays(1).toMinutes();
    private static final BigDecimal MINUTES_PER_HOUR = BigDecimal.valueOf(60);

    public RentalTerms {
        Objects.requireNonNull(hourlyPrice, "hourlyPrice");
        Objects.requireNonNull(increment, "increment");
        Objects.requireNonNull(minimum, "minimum");
        Objects.requireNonNull(maximum, "maximum");
        if (increment.compareTo(MIN_INCREMENT) < 0
                || increment.toMinutes() > MINUTES_PER_DAY
                || !isWholeMinutes(increment)
                || MINUTES_PER_DAY % increment.toMinutes() != 0) {
            throw new ValidationException("INV-VAL-0027", increment.toMinutes());
        }
        if (!isMultipleOf(minimum, increment)
                || !isMultipleOf(maximum, increment)
                || minimum.compareTo(increment) < 0
                || maximum.compareTo(minimum) < 0
                || maximum.compareTo(MAX_DURATION) > 0) {
            throw new ValidationException(
                    "INV-VAL-0028", minimum.toMinutes(), maximum.toMinutes(), increment.toMinutes(), MAX_DAYS);
        }
        if (horizon != null && (horizon.toDays() < 1 || horizon.toDays() > MAX_HORIZON_DAYS)) {
            throw new ValidationException("INV-VAL-0036", horizon.toDays(), MAX_HORIZON_DAYS);
        }
    }

    /**
     * Aralık en uzak rezervasyon tarihinin içinde mi (ADR-0105)? Üyenin erken erişimi sınırı o kadar ileri taşır. Bitişe
     * bakılır: sınırın içinde başlayıp dışına taşan aralık da geçmez.
     */
    public void requireWithinHorizon(TimeRange range, MemberBenefits benefits, Instant now) {
        if (horizon != null) {
            Instant latest = now.plus(horizon).plus(benefits.earlyAccess());
            if (range.end().isAfter(latest)) {
                throw new BusinessException(Reason.CONFLICT, "INV-BUS-0025", latest);
            }
        }
    }

    /** Aralık kiralanabilir mi? Adıma hizalı ({@code INV-VAL-0029}) ve süresi sınırların içinde ({@code INV-VAL-0030}). */
    public void requireFits(TimeRange range) {
        if (!isAligned(range.start()) || !isAligned(range.end())) {
            throw new ValidationException("INV-VAL-0029", range.start(), range.end(), increment.toMinutes());
        }
        Duration duration = range.duration();
        if (duration.compareTo(minimum) < 0 || duration.compareTo(maximum) > 0) {
            throw new ValidationException(
                    "INV-VAL-0030", minimum.toMinutes(), maximum.toMinutes(), duration.toMinutes());
        }
    }

    /** Epoch'tan (UTC) beri tam adım sayısında mı? Saniyenin altı da sıfır olmalı. */
    private boolean isAligned(Instant instant) {
        return instant.equals(instant.truncatedTo(ChronoUnit.SECONDS))
                && instant.getEpochSecond() % increment.toSeconds() == 0;
    }

    /** Aralığın fiyatı: süre (dakika) × saatlik ücret / 60, para biriminin kuruşuna yarım yukarı yuvarlanır. */
    public Money priceOf(TimeRange range) {
        BigDecimal minutes = BigDecimal.valueOf(range.duration().toMinutes());
        int digits = Math.max(hourlyPrice.currency().getDefaultFractionDigits(), 0);
        BigDecimal amount =
                hourlyPrice.amount().multiply(minutes).divide(MINUTES_PER_HOUR, digits, RoundingMode.HALF_UP);
        return new Money(amount, hourlyPrice.currency());
    }

    private static boolean isWholeMinutes(Duration duration) {
        return duration.toSecondsPart() == 0 && duration.toNanosPart() == 0;
    }

    private static boolean isMultipleOf(Duration duration, Duration increment) {
        return isWholeMinutes(duration) && duration.toMinutes() % increment.toMinutes() == 0;
    }
}
