package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.SlotHoldCommands;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Requester;
import com.reservation.platform.security.AuthenticatedService;
import com.reservation.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Slot tutma REST API'si, sürüm 1 (ADR-0032). Tutma etkinliğin alt kaynağıdır: {@code /events/{id}/holds}. Müşteri için
 * okuma uç noktası yok: tutan, kimliği ve bitişi oluşturma yanıtında alır; slotların durumu bölüm listesinde görünür.
 * Servisler için teklif var (ADR-0046): booking-service rezervasyonu açarken tutmayı doğrular.
 */
@Tag(name = "holds", description = "Slot tutma: birkaç dakikalığına, hepsi ya da hiçbiri")
@RestController
@RequestMapping("/api/v{version}/events/{eventId}/holds")
class SlotHoldController {

    private final SlotHoldCommands commands;

    SlotHoldController(SlotHoldCommands commands) {
        this.commands = commands;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "holdSlots",
            summary = "Slotları birkaç dakikalığına tutar",
            description = "Hepsi ya da hiçbiri: slotlardan biri tutulmuş ya da satılmışsa hiçbiri tutulmaz. En çok 10"
                    + " slot. Süre dolunca slotlar kendiliğinden yeniden boşa çıkar.")
    @ApiResponse(
            responseCode = "201",
            description = "Tutuldu",
            headers =
                    @Header(
                            name = "Location",
                            description = "Tutmanın adresi; bırakmak için DELETE",
                            schema = @Schema(type = "string")))
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`), slot sayısı 1-10 değil (`INV-VAL-0021`), aynı slot iki"
                    + " kez (`INV-VAL-0022`) ya da etkinlikte böyle bir slot yok (`INV-VAL-0023`)")
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik yayında değil (`INV-BUS-0009`) ya da başladı (`INV-BUS-0010`); slotlardan biri"
                    + " tutulmuş ya da satılmış (`INV-BUS-0011`); genel satış başlamadı (`INV-BUS-0024`); açık"
                    + " tutma kotası dolu (`INV-BUS-0026`)")
    ResponseEntity<SlotHoldResponse> hold(
            @PathVariable UUID eventId, @Valid @RequestBody HoldSlotsRequest request, AuthenticatedUser user) {
        var hold = commands.hold(new EventId(eventId), request.slots(), requester(user));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(hold.id())
                .toUri();
        return ResponseEntity.created(location).body(SlotHoldResponse.from(hold));
    }

    @DeleteMapping(path = "/{holdId}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "releaseHold",
            summary = "Tutmayı bırakır; slotlar hemen yeniden tutulabilir",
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

    @GetMapping(path = "/{holdId}", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "quoteSlotHold",
            summary = "Tutmanın teklifi: tutan, fiyat, bitiş",
            description = "Yalnızca servisler (booking-service, rezervasyonu açarken). Onayla aynı denetimler, bir şey"
                    + " yazmadan (ADR-0046). Satılmış tutma artık tutma değil.")
    @ApiResponse(responseCode = "200", description = "Tutma geçerli; fiyatı ve bitişi")
    @ApiResponse(responseCode = "400", description = "`holderId` eksik ya da geçersiz (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(
            responseCode = "404",
            description = "Etkinlik yok (`INV-BUS-0001`); tutma yok, süresi doldu, satıldı ya da tutan başkası"
                    + " (`INV-BUS-0012`)")
    @ApiResponse(responseCode = "409", description = "Etkinlik yayında değil (`INV-BUS-0019`)")
    @ApiResponse(
            responseCode = "500",
            description = "Redis'e ulaşılamıyor, tutma tabloda da yok; olup olmadığı bilinmiyor (`INV-SYS-0001`)")
    HoldQuoteResponse quote(@PathVariable UUID eventId, @PathVariable UUID holdId, @RequestParam UUID holderId) {
        return HoldQuoteResponse.from(commands.quote(new EventId(eventId), new HoldId(holdId), holderId));
    }

    @PostMapping(path = "/{holdId}/confirm", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "confirmSlotHold",
            summary = "Tutmayı satar; slotlar SOLD olur",
            description = "Yalnızca servisler (booking-service, ödemeden sonra). Tekrarlanan onay aynı satışı döner;"
                    + " aynı tutma iki kez satılmaz. Fiyat onay anında sabitlenir (ADR-0042).")
    @ApiResponse(responseCode = "200", description = "Satıldı ya da zaten satılmıştı (aynı gövde)")
    @ApiResponse(responseCode = "400", description = "Gövde geçersiz (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(
            responseCode = "404",
            description = "Etkinlik yok (`INV-BUS-0001`); tutma yok, süresi doldu ya da tutan başkası (`INV-BUS-0012`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik yayında değil (`INV-BUS-0019`); slotlardan biri bu arada satıldı (`INV-BUS-0011`)")
    @ApiResponse(
            responseCode = "500",
            description = "Redis'e ulaşılamıyor, tutma tabloda da yok; olup olmadığı bilinmiyor (`INV-SYS-0001`)")
    SlotSaleResponse confirm(
            @PathVariable UUID eventId,
            @PathVariable UUID holdId,
            @Valid @RequestBody ConfirmHoldRequest request,
            AuthenticatedService service) {
        return SlotSaleResponse.from(
                commands.confirm(new EventId(eventId), new HoldId(holdId), request.holderId(), service.clientId()));
    }

    private static Requester requester(AuthenticatedUser user) {
        return new Requester(user.id(), user.isAdmin());
    }
}
