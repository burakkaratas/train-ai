package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.RentalTerms;
import com.reservation.inventory.domain.Resource;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Kaynağın API görünümü: oturma planı. {@code seats} toplam koltuk, yani kaynakta açılan etkinliğin kapasitesi.
 * {@code turnoverMinutes}: etkinlik ya da kiralamadan sonraki hazırlık süresi (ADR-0036). {@code rental}: doğrudan
 * kiralama koşulları (ADR-0037); kaynak doğrudan kiralanmıyorsa yok.
 */
record ResourceResponse(
        UUID id,
        UUID ownerId,
        String name,
        int seats,
        long turnoverMinutes,
        List<SectionResponse> sections,
        @Nullable RentalResponse rental) {

    static ResourceResponse from(Resource resource) {
        return new ResourceResponse(
                resource.id().value(),
                resource.ownerId().value(),
                resource.name(),
                resource.seatCount(),
                resource.turnover().toMinutes(),
                resource.sections().stream()
                        .map(section -> new SectionResponse(
                                section.code().value(),
                                section.seatCount(),
                                section.rows().stream()
                                        .map(row -> new RowResponse(row.label(), row.seats()))
                                        .toList()))
                        .toList(),
                rental(resource.rental()));
    }

    private static @Nullable RentalResponse rental(@Nullable RentalTerms terms) {
        return terms == null
                ? null
                : new RentalResponse(
                        PriceResponse.from(terms.hourlyPrice()),
                        terms.increment().toMinutes(),
                        terms.minimum().toMinutes(),
                        terms.maximum().toMinutes());
    }

    record SectionResponse(String code, int seats, List<RowResponse> rows) {}

    record RowResponse(String label, int seats) {}

    record RentalResponse(PriceResponse hourlyPrice, long incrementMinutes, long minMinutes, long maxMinutes) {}
}
