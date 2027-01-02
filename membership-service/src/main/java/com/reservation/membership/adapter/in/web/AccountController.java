package com.reservation.membership.adapter.in.web;

import com.reservation.membership.application.port.in.AccountCommands;
import com.reservation.membership.application.port.in.AccountQueries;
import com.reservation.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Kullanıcının kendi hesabı, sürüm 1 (ADR-0108): kişisel verisi ve silinmesi. Kimlik token'dan; yolda kimlik yok. */
@Tag(name = "account", description = "Hesap: kişisel veri ve silme")
@RestController
@RequestMapping("/api/v{version}/account")
class AccountController {

    private final AccountCommands commands;
    private final AccountQueries queries;

    AccountController(AccountCommands commands, AccountQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "getAccount",
            summary = "Kullanıcının kişisel verisini döner",
            description = "Ad, e-posta, dil, kayıt ve koşulların kabul anı; Keycloak'tan okunur, serviste saklanmaz.")
    @ApiResponse(responseCode = "200", description = "Kişisel veri")
    @ApiResponse(responseCode = "404", description = "Hesap silinmiş (`MBR-BUS-0012`)")
    ResponseEntity<AccountResponse> get(AuthenticatedUser user) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(AccountResponse.from(queries.get(user.id())));
    }

    @DeleteMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(
            operationId = "deleteAccount",
            summary = "Hesabın silinmesini ister",
            description =
                    "Beklemeden kabul edilir (202), geri alınmaz. Açık üyelikler hemen biter, kalan dönemin ücreti iade"
                            + " edilmez; ardından ad, e-posta ve giriş silinir. Rezervasyonlar geçerli kalır; rezervasyon ve"
                            + " ödeme kayıtları ad ve e-posta olmadan saklanır. Tekrarlanan istek bir şey değiştirmez.")
    @ApiResponse(responseCode = "202", description = "Silme istendi")
    @ApiResponse(responseCode = "409", description = "Sağlayıcı ya da yönetici hesabı (`MBR-BUS-0010`)")
    void delete(AuthenticatedUser user) {
        commands.requestDeletion(user.id(), user.roles());
    }
}
