package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.QuantityHoldCommands;
import com.reservation.inventory.domain.EventId;
import com.reservation.inventory.domain.HoldId;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.SectionCode;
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
 * Ayakta bölümden adet tutma REST API'si, sürüm 1 (ADR-0040). Havuz bölümün kendisidir: tutma bölümün alt kaynağı,
 * {@code /events/{id}/sections/{bölüm}/holds}. Slot tutmasıyla ({@code /events/{id}/holds}) aynı gövdede iki tür
 * olmasın diye ayrı yol: her uç nokta tek bir şekil alır ve döner.
 */
@Tag(name = "quantity-holds", description = "Ayakta bölümden adet tutma: birkaç dakikalığına, hepsi ya da hiçbiri")
@RestController
@RequestMapping("/api/v{version}/events/{eventId}/sections/{section}")
class QuantityHoldController {

    private static final String SECTION_ERRORS =
            "Etkinlikte böyle bir bölüm yok (`INV-VAL-0013`) ya da kod geçersiz (`INV-VAL-0019`)";

    private final QuantityHoldCommands commands;

    QuantityHoldController(QuantityHoldCommands commands) {
        this.commands = commands;
    }

    @PostMapping(path = "/holds", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "holdQuantity",
            summary = "Ayakta bölümden birkaç yeri birkaç dakikalığına tutar",
            description = "Hepsi ya da hiçbiri: yeterli boş yer yoksa hiç tutulmaz. En çok 10 yer. Süre dolunca yerler"
                    + " kendiliğinden havuza döner.")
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
            description = "Gövde geçersiz (`PLT-VAL-0001`), adet 1-10 değil (`INV-VAL-0032`); " + SECTION_ERRORS)
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik yayında değil (`INV-BUS-0009`) ya da başladı (`INV-BUS-0010`); bölüm numaralı, slot"
                    + " seçilerek tutulur (`INV-BUS-0016`); yeterli boş yer yok (`INV-BUS-0017`); genel"
                    + " satış başlamadı (`INV-BUS-0024`); açık tutma kotası dolu (`INV-BUS-0026`)")
    ResponseEntity<QuantityHoldResponse> hold(
            @PathVariable UUID eventId,
            @PathVariable String section,
            @Valid @RequestBody HoldQuantityRequest request,
            AuthenticatedUser user) {
        var hold = commands.hold(new EventId(eventId), new SectionCode(section), request.quantity(), requester(user));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(hold.id())
                .toUri();
        return ResponseEntity.created(location).body(QuantityHoldResponse.from(hold));
    }

    @DeleteMapping(path = "/holds/{holdId}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "releaseQuantityHold",
            summary = "Adet tutmasını bırakır; yerler hemen havuza döner",
            description = "Yalnızca tutan ve ADMIN bırakabilir.")
    @ApiResponse(responseCode = "204", description = "Bırakıldı")
    @ApiResponse(responseCode = "400", description = "Bölüm kodu geçersiz (`INV-VAL-0019`)")
    @ApiResponse(
            responseCode = "404",
            description = "Etkinlik yok (`INV-BUS-0001`); tutma yok, süresi doldu ya da başkasının (`INV-BUS-0012`)")
    @ApiResponse(
            responseCode = "500",
            description = "Redis'e ulaşılamıyor, tutma tabloda da yok; olup olmadığı bilinmiyor (`INV-SYS-0001`)")
    ResponseEntity<Void> release(
            @PathVariable UUID eventId,
            @PathVariable String section,
            @PathVariable UUID holdId,
            AuthenticatedUser user) {
        commands.release(new EventId(eventId), new SectionCode(section), new HoldId(holdId), requester(user));
        return ResponseEntity.noContent().build();
    }

    @GetMapping(path = "/holds/{holdId}", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "quoteQuantityHold",
            summary = "Adet tutmasının teklifi: tutan, fiyat, bitiş",
            description = "Yalnızca servisler (booking-service, rezervasyonu açarken). Onayla aynı denetimler, bir şey"
                    + " yazmadan (ADR-0046). Fiyat bölüm fiyatı × adet.")
    @ApiResponse(responseCode = "200", description = "Tutma geçerli; fiyatı ve bitişi")
    @ApiResponse(
            responseCode = "400",
            description = "`holderId` eksik ya da geçersiz (`PLT-VAL-0001`), bölüm kodu geçersiz (`INV-VAL-0019`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(
            responseCode = "404",
            description = "Etkinlik yok (`INV-BUS-0001`); tutma yok, süresi doldu, satıldı ya da tutan başkası"
                    + " (`INV-BUS-0012`)")
    @ApiResponse(responseCode = "409", description = "Etkinlik yayında değil (`INV-BUS-0019`)")
    @ApiResponse(
            responseCode = "500",
            description = "Redis'e ulaşılamıyor, tutma tabloda da yok; olup olmadığı bilinmiyor (`INV-SYS-0001`)")
    HoldQuoteResponse quote(
            @PathVariable UUID eventId,
            @PathVariable String section,
            @PathVariable UUID holdId,
            @RequestParam UUID holderId) {
        return HoldQuoteResponse.from(
                commands.quote(new EventId(eventId), new SectionCode(section), new HoldId(holdId), holderId));
    }

    @PostMapping(path = "/holds/{holdId}/confirm", version = "1")
    @PreAuthorize("hasRole('SERVICE')")
    @Operation(
            operationId = "confirmQuantityHold",
            summary = "Adet tutmasını satar; havuzun satılanı artar",
            description = "Yalnızca servisler (booking-service, ödemeden sonra). Tekrarlanan onay aynı satışı döner;"
                    + " aynı tutma iki kez satılmaz. Fiyat onay anında sabitlenir: bölüm fiyatı × adet (ADR-0042).")
    @ApiResponse(responseCode = "200", description = "Satıldı ya da zaten satılmıştı (aynı gövde)")
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`) ya da bölüm kodu geçersiz (`INV-VAL-0019`)")
    @ApiResponse(responseCode = "403", description = "Servis değil (`PLT-SEC-0002`)")
    @ApiResponse(
            responseCode = "404",
            description = "Etkinlik yok (`INV-BUS-0001`); tutma yok, süresi doldu ya da tutan başkası (`INV-BUS-0012`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik yayında değil (`INV-BUS-0019`); bölümde satış için yer kalmadı (`INV-BUS-0020`)")
    @ApiResponse(
            responseCode = "500",
            description = "Redis'e ulaşılamıyor, tutma tabloda da yok; olup olmadığı bilinmiyor (`INV-SYS-0001`)")
    QuantitySaleResponse confirm(
            @PathVariable UUID eventId,
            @PathVariable String section,
            @PathVariable UUID holdId,
            @Valid @RequestBody ConfirmHoldRequest request,
            AuthenticatedService service) {
        return QuantitySaleResponse.from(commands.confirm(
                new EventId(eventId),
                new SectionCode(section),
                new HoldId(holdId),
                request.holderId(),
                service.clientId()));
    }

    @GetMapping(path = "/availability", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "getSectionAvailability",
            summary = "Ayakta bölümün kapasitesini ve boş yerini döner",
            description = "Boş yer = kapasite − satılan − tutulan. Redis'e ulaşılamazsa Redis'teki tutmalar sayılmaz;"
                    + " boş yer olduğundan fazla görünebilir, tutmaya çalışan yine 409 alır.")
    @ApiResponse(responseCode = "200", description = "Kapasite ve boş yer")
    @ApiResponse(responseCode = "400", description = SECTION_ERRORS)
    @ApiResponse(responseCode = "404", description = "Etkinlik yok ya da başkasının taslağı (`INV-BUS-0001`)")
    @ApiResponse(
            responseCode = "409",
            description = "Etkinlik taslak (`INV-BUS-0008`) ya da bölüm numaralı, havuzu yok (`INV-BUS-0016`)")
    AvailabilityResponse availability(
            @PathVariable UUID eventId, @PathVariable String section, AuthenticatedUser user) {
        return AvailabilityResponse.from(
                commands.availability(new EventId(eventId), new SectionCode(section), requester(user)));
    }

    private static Requester requester(AuthenticatedUser user) {
        return new Requester(user.id(), user.isAdmin());
    }
}
