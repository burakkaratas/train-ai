package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.RangeHoldCommands;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.ResourceId;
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
 * Aralık tutma REST API'si, sürüm 1 (ADR-0037). Tutma kaynağın alt kaynağıdır: {@code /resources/{id}/holds}. Okuma uç
 * noktası yok: tutan, kimliği, fiyatı ve bitişi oluşturma yanıtında alır; aralığın dolu olduğu programda görünür.
 */
@Tag(name = "range-holds", description = "Kaynağı doğrudan tutma: bir zaman aralığı, birkaç dakikalığına")
@RestController
@RequestMapping("/api/v{version}/resources/{resourceId}/holds")
class RangeHoldController {

    private final RangeHoldCommands commands;

    RangeHoldController(RangeHoldCommands commands) {
        this.commands = commands;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "holdRange",
            summary = "Kaynağı bir zaman aralığı için birkaç dakikalığına tutar",
            description =
                    "Aralık [from, to): başlangıç dahil, bitiş hariç; kaynağın adımına hizalı, süresi kaynağın en kısa"
                            + " ve en uzun süresi arasında. Kaynakta bu aralıkla (ve ardından hazırlık süresiyle) kesişen bir"
                            + " etkinlik ya da tutma varsa tutulmaz. Süre dolunca aralık kendiliğinden yeniden boşa çıkar.")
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
            description = "Gövde geçersiz (`PLT-VAL-0001`), bitiş başlangıçtan sonra değil (`INV-VAL-0024`), başlangıç"
                    + " geçmişte (`INV-VAL-0004`), aralık adıma hizalı değil (`INV-VAL-0029`) ya da süre sınırların"
                    + " dışında (`INV-VAL-0030`)")
    @ApiResponse(responseCode = "404", description = "Kaynak yok (`INV-BUS-0006`)")
    @ApiResponse(
            responseCode = "409",
            description =
                    "Kaynak doğrudan kiralanmıyor (`INV-BUS-0014`) ya da bu aralıkta dolu (`INV-BUS-0013`);"
                            + " aralık en uzak rezervasyon tarihini aşıyor (`INV-BUS-0025`); açık tutma kotası dolu (`INV-BUS-0026`)")
    ResponseEntity<RangeHoldResponse> hold(
            @PathVariable UUID resourceId, @Valid @RequestBody HoldRangeRequest request, AuthenticatedUser user) {
        var hold = commands.hold(new ResourceId(resourceId), request.range(), requester(user));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(hold.id())
                .toUri();
        return ResponseEntity.created(location).body(RangeHoldResponse.from(hold));
    }

    @DeleteMapping(path = "/{holdId}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "releaseRangeHold",
            summary = "Aralık tutmasını bırakır; aralık hemen yeniden tutulabilir",
            description = "Yalnızca tutan ve ADMIN bırakabilir.")
    @ApiResponse(responseCode = "204", description = "Bırakıldı")
    @ApiResponse(
            responseCode = "404",
            description = "Kaynak yok (`INV-BUS-0006`); tutma yok, süresi doldu ya da başkasının (`INV-BUS-0012`)")
    ResponseEntity<Void> release(@PathVariable UUID resourceId, @PathVariable UUID holdId, AuthenticatedUser user) {
        commands.release(new ResourceId(resourceId), new HoldId(holdId), requester(user));
        return ResponseEntity.noContent().build();
    }

    @GetMapping(path = "/{holdId}", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "quoteRangeHold",
            summary = "Aralık tutmasının teklifi: tutan, fiyat, bitiş",
            description = "Yalnızca servisler (booking-service, rezervasyonu açarken). Onayla aynı denetimler, bir şey"
                    + " yazmadan (ADR-0046). Fiyat tutma anındaki fiyat.")
    @ApiResponse(responseCode = "200", description = "Tutma geçerli; fiyatı ve bitişi")
    @ApiResponse(responseCode = "400", description = "`holderId` eksik ya da geçersiz (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(
            responseCode = "404",
            description = "Kaynak yok (`INV-BUS-0006`); tutma yok, süresi doldu, satıldı ya da tutan başkası"
                    + " (`INV-BUS-0012`)")
    HoldQuoteResponse quote(@PathVariable UUID resourceId, @PathVariable UUID holdId, @RequestParam UUID holderId) {
        return HoldQuoteResponse.from(commands.quote(new ResourceId(resourceId), new HoldId(holdId), holderId));
    }

    @PostMapping(path = "/{holdId}/confirm", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "confirmRangeHold",
            summary = "Aralık tutmasını satar; aralık kalıcı olur",
            description = "Yalnızca servisler (booking-service, ödemeden sonra). Aralığın süresi kalkar, programda"
                    + " SOLD görünür. Tekrarlanan onay aynı satışı döner; fiyat tutma anındaki fiyattır (ADR-0042).")
    @ApiResponse(responseCode = "200", description = "Satıldı ya da zaten satılmıştı (aynı gövde)")
    @ApiResponse(responseCode = "400", description = "Gövde geçersiz (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(
            responseCode = "404",
            description = "Kaynak yok (`INV-BUS-0006`); tutma yok, süresi doldu ya da tutan başkası (`INV-BUS-0012`)")
    RangeSaleResponse confirm(
            @PathVariable UUID resourceId,
            @PathVariable UUID holdId,
            @Valid @RequestBody ConfirmHoldRequest request,
            AuthenticatedService service) {
        return RangeSaleResponse.from(commands.confirm(
                new ResourceId(resourceId), new HoldId(holdId), request.holderId(), service.clientId()));
    }

    private static Requester requester(AuthenticatedUser user) {
        return new Requester(user.id(), user.isAdmin());
    }
}
