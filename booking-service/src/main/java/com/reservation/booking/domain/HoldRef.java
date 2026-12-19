package com.reservation.booking.domain;

import com.reservation.platform.error.ValidationException;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * inventory'deki bir tutmanın adresi (ADR-0046). Tutma kendi kimliğiyle değil, bağlı olduğu yerle birlikte bulunur:
 * slot tutması etkinliğin altında, adet tutması etkinliğin bölümünün altında, aralık tutması kaynağın altında.
 */
public sealed interface HoldRef {

    HoldKind kind();

    UUID holdId();

    /** Etkinliğin numaralı slotları (ADR-0032). */
    record Slot(UUID eventId, UUID holdId) implements HoldRef {

        public Slot {
            Objects.requireNonNull(eventId, "eventId");
            Objects.requireNonNull(holdId, "holdId");
        }

        @Override
        public HoldKind kind() {
            return HoldKind.SLOT;
        }
    }

    /** Etkinliğin ayakta bölümünden adet (ADR-0040). */
    record Quantity(UUID eventId, String section, UUID holdId) implements HoldRef {

        /** inventory'deki bölüm kodu kuralı; uymayan kod inventory'ye gitmeden 400. */
        private static final Pattern SECTION_CODE = Pattern.compile("[A-Z0-9][A-Z0-9-]{0,15}");

        public Quantity {
            Objects.requireNonNull(eventId, "eventId");
            Objects.requireNonNull(holdId, "holdId");
            if (!SECTION_CODE.matcher(section).matches()) {
                throw new ValidationException("BKG-VAL-0002", section);
            }
        }

        @Override
        public HoldKind kind() {
            return HoldKind.QUANTITY;
        }
    }

    /** Kaynakta zaman aralığı (ADR-0037). */
    record Range(UUID resourceId, UUID holdId) implements HoldRef {

        public Range {
            Objects.requireNonNull(resourceId, "resourceId");
            Objects.requireNonNull(holdId, "holdId");
        }

        @Override
        public HoldKind kind() {
            return HoldKind.RANGE;
        }
    }

    /**
     * İstekteki alanlardan. Türün gerektirdiği alanlar dolu, diğerleri boş olmalı ({@code BKG-VAL-0001}): slot için
     * {@code eventId}, adet için {@code eventId} ve {@code section}, aralık için {@code resourceId}.
     */
    static HoldRef of(
            HoldKind kind, UUID holdId, @Nullable UUID eventId, @Nullable String section, @Nullable UUID resourceId) {
        return switch (kind) {
            case SLOT -> {
                if (eventId == null || section != null || resourceId != null) {
                    throw new ValidationException("BKG-VAL-0001", kind);
                }
                yield new Slot(eventId, holdId);
            }
            case QUANTITY -> {
                if (eventId == null || section == null || resourceId != null) {
                    throw new ValidationException("BKG-VAL-0001", kind);
                }
                yield new Quantity(eventId, section, holdId);
            }
            case RANGE -> {
                if (resourceId == null || eventId != null || section != null) {
                    throw new ValidationException("BKG-VAL-0001", kind);
                }
                yield new Range(resourceId, holdId);
            }
        };
    }
}
