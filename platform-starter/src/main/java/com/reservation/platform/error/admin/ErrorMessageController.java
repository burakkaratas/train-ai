package com.reservation.platform.error.admin;

import com.reservation.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Hata mesajlarını deploy etmeden değiştirme API'si, yalnızca ADMIN (ADR-0026). Veritabanı olan her serviste aynı adreste;
 * her servis kendi kodlarını ve platformun kodlarını kendi şemasında tutar.
 *
 * <p>Etkinlik API'sindeki komut kuralının (ADR-0011) istisnası: burada iş anlamı taşıyan bir komut yok, yerine konan
 * bir değer var. {@code PUT} bunu söyler: aynı istek iki kez gönderilse de sonuç aynıdır.
 *
 * <p>Yol sabit ({@code /api/v1/...}), eşlemede sürüm özniteliği ({@code version = "1"}) yok: API sürümlemesini
 * (ADR-0011) yalnızca inventory-service açmış. Sürüm özniteliği, sürümlemesi açık olmayan serviste uygulamayı açtırmaz
 * ("API version specified, but no ApiVersionStrategy configured"); özniteliksiz eşleme ise her iki serviste de çalışır.
 */
@Tag(name = "error-messages", description = "Hata mesajlarının veritabanındaki değişiklikleri (yalnızca ADMIN)")
@RestController
@RequestMapping("/api/v1/admin/error-messages")
class ErrorMessageController {

    private final ErrorMessageAdministration administration;

    ErrorMessageController(ErrorMessageAdministration administration) {
        this.administration = administration;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            operationId = "listErrorMessageOverrides",
            summary = "Veritabanındaki mesaj değişikliklerini listeler",
            description = "Yalnızca değişiklikler: listede olmayan her kod dosyadaki mesajı kullanır.")
    @ApiResponse(responseCode = "200", description = "Değişiklikler, koda ve dile göre sıralı")
    List<ErrorMessageResponse> list() {
        return administration.list().stream().map(ErrorMessageResponse::from).toList();
    }

    @PutMapping("/{code}/{locale}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(
            operationId = "putErrorMessageOverride",
            summary = "Bir kodun bir dildeki mesajını değiştirir",
            description = "Değişiklik hemen geçerli olur, deploy gerekmez. Mesaj Java MessageFormat biçimindedir ve"
                    + " dosyadaki mesajla aynı sayıda parametre almalıdır.")
    @ApiResponse(responseCode = "200", description = "Kaydedildi")
    @ApiResponse(
            responseCode = "400",
            description = "Dil desteklenmiyor (`PLT-VAL-0008`), mesaj geçerli bir MessageFormat değil (`PLT-VAL-0009`),"
                    + " parametre sayısı farklı (`PLT-VAL-0010`) ya da gövde geçersiz (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "404", description = "Katalogda böyle bir anahtar yok (`PLT-BUS-0001`)")
    ErrorMessageResponse put(
            @PathVariable String code,
            @PathVariable String locale,
            @Valid @RequestBody ErrorMessageRequest request,
            AuthenticatedUser user) {
        return ErrorMessageResponse.from(administration.put(code, locale, request.message(), user.id()));
    }

    @DeleteMapping("/{code}/{locale}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            operationId = "deleteErrorMessageOverride",
            summary = "Değişikliği siler; dosyadaki mesaj geri gelir",
            description = "Değişiklik yoksa da 204 döner.")
    @ApiResponse(responseCode = "204", description = "Silindi")
    @ApiResponse(responseCode = "400", description = "Dil desteklenmiyor (`PLT-VAL-0008`)")
    void delete(@PathVariable String code, @PathVariable String locale) {
        administration.delete(code, locale);
    }
}
