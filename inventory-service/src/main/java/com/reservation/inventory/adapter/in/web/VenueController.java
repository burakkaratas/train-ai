package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.VenueCommands;
import com.reservation.inventory.application.port.in.VenueCommands.DefineVenueCommand;
import com.reservation.inventory.application.port.in.VenueQueries;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.VenueId;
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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Salon REST API'si, sürüm 1 (ADR-0031). Salonu sağlayıcı tanımlar; oturma planını herkes görür. Salon değişmez:
 * güncelleme ve silme uç noktası yok, düzen değişirse yeni salon tanımlanır.
 */
@Tag(name = "venues", description = "Salonlar: oturma düzeni (bölüm, sıra, koltuk)")
@RestController
@RequestMapping("/api/v{version}/venues")
class VenueController {

    private final VenueCommands commands;
    private final VenueQueries queries;

    VenueController(VenueCommands commands, VenueQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "defineVenue",
            summary = "Salon tanımlar",
            description =
                    "Sahibi token'daki kullanıcıdır; salonda yalnızca sahibi ve ADMIN etkinlik açar. En çok 20.000"
                            + " koltuk, bir sırada en çok 200.")
    @ApiResponse(
            responseCode = "201",
            description = "Tanımlandı",
            headers = @Header(name = "Location", description = "Yeni salonun adresi"))
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`) ya da düzen kurallara uymuyor (`INV-VAL-0006` ..."
                    + " `INV-VAL-0011`, `INV-VAL-0017`, `INV-VAL-0019`, `INV-VAL-0020`)")
    ResponseEntity<VenueResponse> define(@Valid @RequestBody DefineVenueRequest request, AuthenticatedUser user) {
        var venue = commands.define(
                new DefineVenueCommand(request.name(), request.toDomain()), new Requester(user.id(), user.isAdmin()));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(venue.id())
                .toUri();
        return ResponseEntity.created(location).body(VenueResponse.from(venue));
    }

    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(operationId = "getVenue", summary = "Salonun oturma planını döner")
    @ApiResponse(responseCode = "200", description = "Salon")
    @ApiResponse(responseCode = "404", description = "Salon yok (`INV-BUS-0006`)")
    VenueResponse get(@PathVariable UUID id) {
        return VenueResponse.from(queries.get(new VenueId(id)));
    }
}
