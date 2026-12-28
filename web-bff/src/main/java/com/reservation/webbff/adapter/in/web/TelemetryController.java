package com.reservation.webbff.adapter.in.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tarayıcının ölçümleri (ADR-0100): Collector dışarı açılmaz, ölçüm uygulamanın kendi kökenine ve oturumuyla gelir. Oturum
 * ve CSRF belirteci her yazan istekteki gibi gerekir; dışarıdan gelen veri metriğe giremez.
 */
@RestController
@RequestMapping("/api/telemetry")
@Tag(name = "Tarayıcı ölçümleri", description = "Web Vitals ve yakalanmamış hatalar")
class TelemetryController {

    private final BrowserTelemetry telemetry;

    TelemetryController(BrowserTelemetry telemetry) {
        this.telemetry = telemetry;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("isAuthenticated()")
    @Operation(operationId = "recordTelemetry", summary = "Web Vitals ölçümlerini ve yakalanmamış hataları kaydeder")
    void record(@Valid @RequestBody TelemetryRequest request) {
        telemetry.record(request);
    }
}
