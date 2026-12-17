package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * {@code POST /api/v1/venues} gövdesi. Liste uzunlukları gövdenin boyutunu sınırlar (en çok 50 bölüm, bölümde 100 sıra);
 * kodların biçimi, tekrarlar, sıradaki koltuk sayısı ve salonun toplam koltuğu domain kuralıdır ({@code Venue}).
 *
 * <pre>{@code
 * {"name": "Ankara Arena", "sections": [
 *   {"code": "A", "rows": [{"label": "1", "seats": 20}, {"label": "2", "seats": 22}]}]}
 * }</pre>
 */
record DefineVenueRequest(
        @NotBlank @Size(max = 200) String name,
        @NotEmpty @Size(max = 50) List<@Valid @NotNull SectionRequest> sections) {

    List<Section> toDomain() {
        return sections.stream().map(SectionRequest::toDomain).toList();
    }

    record SectionRequest(
            @NotNull String code, @NotEmpty @Size(max = 100) List<@Valid @NotNull RowRequest> rows) {

        Section toDomain() {
            return new Section(
                    new SectionCode(code),
                    rows.stream()
                            .map(row -> new SeatRow(row.label(), row.seats()))
                            .toList());
        }
    }

    record RowRequest(@NotNull String label, int seats) {}
}
