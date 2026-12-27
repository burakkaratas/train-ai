package com.reservation.inventory.adapter.in.web;

import com.reservation.inventory.application.port.in.ResourceCommands;
import com.reservation.inventory.application.port.in.ResourceCommands.DefineResourceCommand;
import com.reservation.inventory.application.port.in.ResourceQueries;
import com.reservation.inventory.domain.Requester;
import com.reservation.inventory.domain.ResourceId;
import com.reservation.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Kaynak REST API'si, sürüm 1 (ADR-0031). Kaynağı sağlayıcı tanımlar; oturma planını herkes görür. Kaynak değişmez:
 * güncelleme ve silme uç noktası yok, düzen değişirse yeni kaynak tanımlanır; tek değişiklik kapatılması (ADR-0094).
 */
@Tag(name = "resources", description = "Kaynaklar: oturma düzeni (bölüm, sıra, slot) ve program")
@RestController
@RequestMapping("/api/v{version}/resources")
class ResourceController {

    private final ResourceCommands commands;
    private final ResourceQueries queries;

    ResourceController(ResourceCommands commands, ResourceQueries queries) {
        this.commands = commands;
        this.queries = queries;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "defineResource",
            summary = "Kaynak tanımlar",
            description =
                    "Sahibi token'daki kullanıcıdır; kaynakta yalnızca sahibi ve ADMIN etkinlik açar. En çok 20.000"
                            + " slot, bir sırada en çok 200.")
    @ApiResponse(
            responseCode = "201",
            description = "Tanımlandı",
            headers =
                    @Header(name = "Location", description = "Yeni kaynağın adresi", schema = @Schema(type = "string")))
    @ApiResponse(
            responseCode = "400",
            description = "Gövde geçersiz (`PLT-VAL-0001`) ya da düzen kurallara uymuyor (`INV-VAL-0006` ..."
                    + " `INV-VAL-0011`, `INV-VAL-0017`, `INV-VAL-0019`, `INV-VAL-0020`)"
                    + " ya da hazırlık süresi 0 ile 1440 dakika arasında değil (`INV-VAL-0025`) ya da kiralama koşulları"
                    + " geçersiz (`INV-VAL-0027`, `INV-VAL-0028`)")
    ResponseEntity<ResourceResponse> define(@Valid @RequestBody DefineResourceRequest request, AuthenticatedUser user) {
        var resource = commands.define(
                new DefineResourceCommand(
                        request.name(), request.toDomain(), request.turnover(), request.rentalTerms()),
                new Requester(user.id(), user.isAdmin()));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(resource.id())
                .toUri();
        return ResponseEntity.created(location).body(ResourceResponse.from(resource));
    }

    @PostMapping(path = "/{id}/close", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "closeResource",
            summary = "Kaynağı kapatır",
            description = "Kapalı kaynakta yeni aralık tutması ve yeni etkinlik açılmaz; açık aralık tutmaları silinir,"
                    + " onaylı aralık rezervasyonları iptal edilir ve iade edilir (ADR-0094). Yayındaki etkinliklerine"
                    + " dokunulmaz: sağlayıcı onları ayrıca iptal eder. Yeniden açılmaz; yenisi tanımlanır.")
    @ApiResponse(responseCode = "200", description = "Kapatıldı")
    @ApiResponse(responseCode = "403", description = "Kaynak sizin değil (`INV-BUS-0007`)")
    @ApiResponse(responseCode = "404", description = "Kaynak yok (`INV-BUS-0006`)")
    @ApiResponse(responseCode = "409", description = "Kaynak zaten kapatılmış (`INV-BUS-0023`)")
    ResourceResponse close(@PathVariable UUID id, AuthenticatedUser user) {
        return ResourceResponse.from(commands.close(new ResourceId(id), new Requester(user.id(), user.isAdmin())));
    }

    @GetMapping(path = "/{id}/schedule", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "getResourceSchedule",
            summary = "Kaynağın programını döner",
            description = "[from, to) ile kesişen yayınlanmış etkinlikler, başlangıca göre: salonun seansları, odanın"
                    + " haftası. Taslaklar görünmez. En çok 31 gün.")
    @ApiResponse(responseCode = "200", description = "Program")
    @ApiResponse(
            responseCode = "400",
            description = "to, from'dan sonra değil ya da aralık 31 günden uzun (`INV-VAL-0026`); parametre eksik"
                    + " (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "404", description = "Kaynak yok (`INV-BUS-0006`)")
    ScheduleResponse schedule(@PathVariable UUID id, @RequestParam Instant from, @RequestParam Instant to) {
        return ScheduleResponse.from(id, from, to, queries.schedule(new ResourceId(id), from, to));
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listResources",
            summary = "Açık kaynakları sayfa sayfa listeler",
            description = "Müşterinin keşfet ekranı için (ADR-0097): kapatılmamış kaynaklar kimliğe göre; rentable=true"
                    + " yalnızca doğrudan kiralanabilenleri (kiralama koşulu olanları) verir. mine=true: yalnızca"
                    + " kullanıcının kendi kaynakları, kapatılmışlar dahil, yeniden eskiye (ADR-0098); sahip token'dan"
                    + " gelir. Sonraki sayfa için yanıttaki next değeri after olarak gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa kaynak")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    ResourcePageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after,
            @RequestParam(defaultValue = "false") boolean rentable,
            @Parameter(description = "true: yalnızca token'daki kullanıcının kendi kaynakları, yeniden eskiye")
                    @RequestParam(defaultValue = "false")
                    boolean mine,
            AuthenticatedUser user) {
        var cursor = after == null ? null : new ResourceId(after);
        return ResourcePageResponse.from(
                mine
                        ? queries.listOwned(cursor, limit, rentable, new Requester(user.id(), user.isAdmin()))
                        : queries.list(cursor, limit, rentable));
    }

    /** SERVICE da okur (ADR-0057): booking, sağlayıcısı yazılmamış eski kiralamaları kaynağın sahibiyle doldurur. */
    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'SERVICE')")
    @Operation(operationId = "getResource", summary = "Kaynağın oturma planını döner")
    @ApiResponse(responseCode = "200", description = "Kaynak")
    @ApiResponse(responseCode = "404", description = "Kaynak yok (`INV-BUS-0006`)")
    ResourceResponse get(@PathVariable UUID id) {
        return ResourceResponse.from(queries.get(new ResourceId(id)));
    }
}
