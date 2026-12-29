package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.domain.Money;
import com.reservation.inventory.domain.SectionCode;
import com.reservation.inventory.domain.SectionPrice;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * {@code POST /api/v1/events} gövdesi.
 *
 * <p>API modelleri (DTO) domain nesnelerinden ayrıdır: API sözleşmesi domain'den bağımsız değişebilmeli. Bean Validation
 * sadece BİÇİMİ denetler (boş mu, liste ne kadar uzun). "Başlangıç gelecekte olmalı", "kaynağın her bölümünün fiyatı
 * var" gibi İŞ kuralları domain'dedir ({@code Event}), çünkü saate ve kaynağa bağlıdır.
 *
 * <p>step-04.3'te "venue" metni ve {@code capacity} kalktı, {@code resourceId} ve {@code prices} geldi (ADR-0031):
 * v1'de bilerek yapılan kırıcı değişiklik, henüz istemci yoktu.
 *
 * <p>step-04.8'de {@code endsAt} geldi (ADR-0036): etkinliğin kaynağı kapladığı aralığın sonu. Zorunlu: süre her
 * etkinlikte farklı (film, konser, toplantı).
 */
record CreateEventRequest(
        // Genel "boyut" mesajı yerine servisin kendi kodu (ADR-0017): mesajı errors/messages_*.properties dosyasında.
        @NotBlank @Size(max = 200, message = "{INV-VAL-0005}")
        String name,

        @NotNull UUID resourceId,
        @NotNull Instant startsAt,
        @NotNull Instant endsAt,
        @NotEmpty @Size(max = 50) List<@Valid @NotNull PriceRequest> prices,

        @Schema(
                description =
                        "Genel satış başlangıcı (ADR-0105); yoksa yayınlanınca açık. Üye, planının erken erişimi kadar önce tutar.")
        @Nullable
        Instant saleOpensAt) {

    List<SectionPrice> sectionPrices() {
        return prices.stream().map(PriceRequest::toDomain).toList();
    }

    /** Bir bölümün fiyatı: {@code {"section": "A", "amount": 750.00, "currency": "TRY"}}. */
    record PriceRequest(
            @NotNull String section,
            @NotNull BigDecimal amount,
            @NotNull String currency) {

        SectionPrice toDomain() {
            return new SectionPrice(new SectionCode(section), Money.of(amount, currency));
        }
    }
}
