package com.reservation.webbff.adapter.in.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Tarayıcının ölçtükleri (ADR-0100). Gövdeyi tarayıcı yazar, güvenilmez: ölçüm adları kapalı küme (metrikte seri başına
 * bir değer), metinler ve listeler sınırlı (log satırının boyu).
 */
@Schema(description = "Tarayıcıdaki ölçümler ve yakalanmamış hatalar")
public record TelemetryRequest(
        @Schema(description = "Ölçümü gönderen uygulama") @NotNull
        WebApp app,

        @Schema(description = "Web Vitals; sayfa gizlenirken bir kez gönderilir") @NotNull @Size(max = 10)
        List<@Valid @NotNull Vital> vitals,

        @Schema(description = "Yakalanmamış JavaScript hataları") @NotNull @Size(max = 10)
        List<@Valid @NotNull BrowserError> errors) {

    /** İki uygulama (web/apps). */
    public enum WebApp {
        CUSTOMER,
        PROVIDER
    }

    /** Web Vitals adları; {@code CLS} birimsiz, diğerleri süre. */
    public enum VitalName {
        CLS,
        FCP,
        INP,
        LCP,
        TTFB
    }

    /** Tek ölçüm. Üst sınır on dakika: arka planda açılan sekmenin uçuk değeri histogramın toplamını bozmasın. */
    @Schema(description = "Tek ölçüm")
    public record Vital(
            @Schema(description = "Ölçümün adı", example = "LCP") @NotNull
            VitalName name,

            @Schema(description = "Süreler milisaniye, CLS birimsiz", example = "1240.5")
            @DecimalMin("0")
            @DecimalMax("600000")
            double value) {}

    /** Yakalanmamış hata. Adres değil rota kalıbı gelir: adresteki kimlikler loga yazılmaz. */
    @Schema(description = "Yakalanmamış JavaScript hatası")
    public record BrowserError(
            @Schema(description = "Hatanın türü", example = "TypeError") @NotBlank @Size(max = 100)
            String type,

            @Schema(description = "Hatanın mesajı", example = "x is not a function") @NotNull @Size(max = 500)
            String message,

            @Schema(description = "Rota kalıbı, kimliksiz", example = "/bookings/$bookingId")
            @NotNull
            @Size(max = 100)
            @Pattern(regexp = "/[A-Za-z$/-]*")
            String page,

            @Schema(description = "Çağrı yığınının başı", nullable = true) @Size(max = 2000) @Nullable
            String stack) {}
}
