package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.SeatHoldCommands;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Requester;
import com.reservation.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Koltuk tutma REST API'si, sürüm 1 (ADR-0032). Tutma etkinliğin alt kaynağıdır: {@code /events/{id}/holds}. Okuma uç
 * noktası yok: tutan, kimliği ve bitişi oluşturma yanıtında alır; koltukların durumu bölüm listesinde görünür.
 */
@Tag(name = "holds", description = "Koltuk tutma: birkaç dakikalığına, hepsi ya da hiçbiri")
@RestController
@RequestMapping("/api/v{version}/events/{eventId}/holds")
class SeatHoldController {

    private final SeatHoldCommands commands;

    SeatHoldController(SeatHoldCommands commands) {
        this.commands = commands;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "holdSeats",
            summary = "Koltukları birkaç dakikalığına tutar",
            description = "Hepsi ya da hiçbiri: koltuklardan biri tutulmuş ya da satılmışsa hiçbiri tutulmaz. En çok 10"
                    + " koltuk. Süre dolunca koltuklar kendiliğinden yeniden boşa çıkar.")
    @ApiResponse(
            responseCode = "201",
            description = "Tutuldu",
            headers = @Header(name = "Location", description = "Tutmanın adresi; bırakmak için DELETE"))
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`), koltuk sayısı 1-10 değil (`INV-VAL-0021`), aynı koltuk iki"
                    + " kez (`INV-VAL-0022`) ya da etkinlikte böyle bir koltuk yok (`INV-VAL-0023`)")
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik yayında değil (`INV-BUS-0009`) ya da başladı (`INV-BUS-0010`); koltuklardan biri"
                    + " tutulmuş ya da satılmış (`INV-BUS-0011`)")
    ResponseEntity<SeatHoldResponse> hold(
            @PathVariable UUID eventId, @Valid @RequestBody HoldSeatsRequest request, AuthenticatedUser user) {
        var hold = commands.hold(new EventId(eventId), request.seats(), requester(user));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(hold.id())
                .toUri();
        return ResponseEntity.created(location).body(SeatHoldResponse.from(hold));
    }

    @DeleteMapping(path = "/{holdId}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "releaseHold",
            summary = "Tutmayı bırakır; koltuklar hemen yeniden tutulabilir",
            description = "Yalnızca tutan ve ADMIN bırakabilir.")
    @ApiResponse(responseCode = "204", description = "Bırakıldı")
    @ApiResponse(
            responseCode = "404",
            description = "Etkinlik yok (`INV-BUS-0001`); tutma yok, süresi doldu ya da başkasının (`INV-BUS-0012`)")
    @ApiResponse(
            responseCode = "500",
            description = "Redis'e ulaşılamıyor, tutma tabloda da yok; olup olmadığı bilinmiyor (`INV-SYS-0001`)")
    ResponseEntity<Void> release(@PathVariable UUID eventId, @PathVariable UUID holdId, AuthenticatedUser user) {
        commands.release(new EventId(eventId), new HoldId(holdId), requester(user));
        return ResponseEntity.noContent().build();
    }

    private static Requester requester(AuthenticatedUser user) {
        return new Requester(user.id(), user.isAdmin());
    }
}
