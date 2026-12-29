package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.RentalTerms;
import com.reservation.inventory.domain.Resource;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Kaynağın API görünümü: oturma planı. {@code slots} numaralı slotların toplamı, {@code capacity} kaynağa kaç kişi
 * girdiği: slotlar ve ayakta bölümlerin kapasitesi (ADR-0040).
 * {@code turnoverMinutes}: etkinlik ya da kiralamadan sonraki hazırlık süresi (ADR-0036). {@code rental}: doğrudan
 * kiralama koşulları (ADR-0037); kaynak doğrudan kiralanmıyorsa yok.
 */
record ResourceResponse(
        UUID id,
        UUID ownerId,
        String name,
        int slots,
        int capacity,
        long turnoverMinutes,
        List<SectionResponse> sections,
        @Nullable RentalResponse rental,

        @Schema(description = "Kapatıldığı an (ADR-0094); açık kaynakta yok") @Nullable
        Instant closedAt) {

    static ResourceResponse from(Resource resource) {
        return new ResourceResponse(
                resource.id().value(),
                resource.ownerId().value(),
                resource.name(),
                resource.slotCount(),
                resource.capacity(),
                resource.turnover().toMinutes(),
                resource.sections().stream()
                        .map(section -> new SectionResponse(
                                section.code().value(),
                                section.slotCount(),
                                section.capacity(),
                                section.isStanding(),
                                section.rows().stream()
                                        .map(row -> new RowResponse(row.label(), row.slots()))
                                        .toList()))
                        .toList(),
                rental(resource.rental()),
                resource.closedAt());
    }

    private static @Nullable RentalResponse rental(@Nullable RentalTerms terms) {
        return terms == null
                ? null
                : new RentalResponse(
                        PriceResponse.from(terms.hourlyPrice()),
                        terms.increment().toMinutes(),
                        terms.minimum().toMinutes(),
                        terms.maximum().toMinutes(),
                        terms.horizon() == null ? null : terms.horizon().toDays());
    }

    /**
     * @param standing ayakta bölüm: sırası yok, havuzundan adet tutulur ({@code capacity} kadar)
     */
    record SectionResponse(String code, int slots, int capacity, boolean standing, List<RowResponse> rows) {}

    record RowResponse(String label, int slots) {}

    record RentalResponse(
            PriceResponse hourlyPrice,
            long incrementMinutes,
            long minMinutes,
            long maxMinutes,
            @Nullable Long horizonDays) {}
}
