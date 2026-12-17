package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.SeatRow;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code POST /api/v1/resources} gövdesi. Liste uzunlukları gövdenin boyutunu sınırlar (en çok 50 bölüm, bölümde 100 sıra);
 * kodların biçimi, tekrarlar, sıradaki koltuk sayısı ve kaynağın toplam koltuğu domain kuralıdır ({@code Resource}).
 *
 * <pre>{@code
 * {"name": "Ankara Arena", "turnoverMinutes": 30, "sections": [
 *   {"code": "A", "rows": [{"label": "1", "seats": 20}, {"label": "2", "seats": 22}]}]}
 * }</pre>
 *
 * @param turnoverMinutes bir etkinlik bittikten sonra kaynağın hazırlanma süresi (ADR-0036): temizlik, set değişimi. Yoksa
 *     0. Bu sürede kaynakta başka etkinlik başlayamaz.
 */
record DefineResourceRequest(
        @NotBlank @Size(max = 200) String name,
        @Nullable Integer turnoverMinutes,
        @NotEmpty @Size(max = 50) List<@Valid @NotNull SectionRequest> sections) {

    Duration turnover() {
        return Duration.ofMinutes(turnoverMinutes == null ? 0 : turnoverMinutes);
    }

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
