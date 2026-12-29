package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.RentalTerms;
import com.reservation.inventory.domain.Section;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SlotRow;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code POST /api/v1/resources} gövdesi. Liste uzunlukları gövdenin boyutunu sınırlar (en çok 50 bölüm, bölümde 100 sıra);
 * kodların biçimi, tekrarlar, sıradaki slot sayısı, kaynağın toplam slotu ve kiralama koşulları domain kuralıdır
 * ({@code Resource}, {@code RentalTerms}).
 *
 * <pre>{@code
 * {"name": "Ankara Arena", "turnoverMinutes": 30, "sections": [
 *   {"code": "A", "rows": [{"label": "1", "slots": 20}, {"label": "2", "slots": 22}]},
 *   {"code": "SAHA", "capacity": 2000}]}
 *
 * {"name": "Toplantı Odası 3", "turnoverMinutes": 15, "rental": {
 *   "hourlyPrice": {"amount": 400, "currency": "TRY"}, "incrementMinutes": 30, "minMinutes": 60, "maxMinutes": 480}}
 * }</pre>
 *
 * @param turnoverMinutes bir etkinlik ya da kiralama bittikten sonra kaynağın hazırlanma süresi (ADR-0036): temizlik,
 *     set değişimi. Yoksa 0. Bu sürede kaynakta başka etkinlik ya da kiralama başlayamaz.
 * @param sections oturma düzeni; yoksa ya da boşsa kaynakta slotlu etkinlik açılmaz (toplantı odası)
 * @param rental doğrudan kiralama koşulları (ADR-0037); yoksa kaynak doğrudan kiralanmaz
 */
record DefineResourceRequest(
        @NotBlank @Size(max = 200) String name,
        @Nullable Integer turnoverMinutes,
        @Nullable @Size(max = 50) List<@Valid @NotNull SectionRequest> sections,
        @Nullable @Valid RentalRequest rental) {

    Duration turnover() {
        return Duration.ofMinutes(turnoverMinutes == null ? 0 : turnoverMinutes);
    }

    List<Section> toDomain() {
        return sections == null
                ? List.of()
                : sections.stream().map(SectionRequest::toDomain).toList();
    }

    @Nullable
    RentalTerms rentalTerms() {
        return rental == null ? null : rental.toDomain();
    }

    /**
     * Bölüm: ya sıraları (numaralı) ya da kapasitesi (ayakta, ADR-0040) verilir, ikisi birden değil.
     *
     * @param rows numaralı bölümün sıraları; ayakta bölümde yok
     * @param capacity ayakta bölümün kapasitesi (saha, yoga dersi); numaralı bölümde yok
     */
    record SectionRequest(
            @NotNull String code,
            @Nullable @Size(max = 100) List<@Valid @NotNull RowRequest> rows,
            @Nullable Integer capacity) {

        Section toDomain() {
            List<SlotRow> slotRows = rows == null
                    ? List.of()
                    : rows.stream()
                            .map(row -> new SlotRow(row.label(), row.slots()))
                            .toList();
            return new Section(new SectionCode(code), slotRows, capacity == null ? 0 : capacity);
        }
    }

    record RowRequest(@NotNull String label, int slots) {}

    /**
     * Kiralama koşulları. Adım 5 dakika ile 24 saat arası ve günü tam böler; en kısa ve en uzun süre adımın katı.
     *
     * @param hourlyPrice saatlik ücret; kiralamanın fiyatı süre × saatlik ücret
     */
    record RentalRequest(
            @NotNull @Valid MoneyRequest hourlyPrice,
            int incrementMinutes,
            int minMinutes,
            int maxMinutes,

            @Schema(description = "En uzak rezervasyon tarihi, bugünden gün (ADR-0105); yoksa sınır yok.") @Nullable
            Integer horizonDays) {

        RentalTerms toDomain() {
            return new RentalTerms(
                    Money.of(hourlyPrice.amount(), hourlyPrice.currency()),
                    Duration.ofMinutes(incrementMinutes),
                    Duration.ofMinutes(minMinutes),
                    Duration.ofMinutes(maxMinutes),
                    horizonDays == null ? null : Duration.ofDays(horizonDays));
        }
    }

    /** {@code {"amount": 400, "currency": "TRY"}}. */
    record MoneyRequest(@NotNull BigDecimal amount, @NotNull String currency) {}
}
