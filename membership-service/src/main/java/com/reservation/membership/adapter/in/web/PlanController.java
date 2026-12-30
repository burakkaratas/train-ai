package com.reservation.membership.adapter.in.web;

import com.reservation.membership.application.port.in.MembershipQueries;
import com.reservation.membership.application.port.in.PlanCommands;
import com.reservation.membership.application.port.in.PlanQueries;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.Plan;
import com.reservation.membership.domain.PlanId;
import com.reservation.membership.domain.ProviderId;
import com.reservation.membership.domain.Requester;
import com.reservation.platform.concurrency.ExpectedVersion;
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
 * Üyelik planlarının REST API'si, sürüm 1 (ADR-0103). Planı sağlayıcı yönetir, herkes okur. Yayınlanmış sürümü
 * değiştiren ya da silen uç nokta yok.
 */
@Tag(name = "plans", description = "Üyelik planları: sağlayıcının sürümlü plan kataloğu")
@RestController
@RequestMapping("/api/v{version}/plans")
class PlanController {

    private static final String ETAG =
            "Planın hâli, ör. `\"0\"`; değiştiren komutun If-Match başlığına yazılır. Sürümün numarası değildir.";

    private static final String TERMS_INVALID = "Gövde geçersiz (`PLT-VAL-0001`), ücret ya da para birimi geçersiz"
            + " (`MBR-VAL-0001`, `MBR-VAL-0002`) ya da koşullardan biri sınırının dışında (`MBR-VAL-0003` ..."
            + " `MBR-VAL-0006`)";

    private static final String NOT_MANAGED = "Plan yok ya da sizin değil (`MBR-BUS-0001`)";

    private final PlanCommands commands;
    private final PlanQueries queries;
    private final MembershipQueries memberships;

    PlanController(PlanCommands commands, PlanQueries queries, MembershipQueries memberships) {
        this.commands = commands;
        this.queries = queries;
        this.memberships = memberships;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "openPlan",
            summary = "Üyelik planı açar",
            description = "Taslak yok: plan 1. sürümüyle hemen yayındadır. Sahibi token'daki kullanıcıdır.")
    @ApiResponse(
            responseCode = "201",
            description = "Açıldı",
            headers = {
                @Header(name = "Location", description = "Yeni planın adresi", schema = @Schema(type = "string")),
                @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string"))
            })
    @ApiResponse(responseCode = "400", description = TERMS_INVALID)
    ResponseEntity<PlanResponse> open(@Valid @RequestBody OpenPlanRequest request, AuthenticatedUser user) {
        Plan plan = commands.open(request.name(), request.terms().toDomain(), requester(user));
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(plan.id())
                .toUri();
        return ResponseEntity.created(location).eTag(etag(plan)).body(PlanResponse.from(plan));
    }

    @PostMapping(path = "/{id}/versions", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "publishPlanVersion",
            summary = "Planın yeni sürümünü yayınlar",
            description =
                    "Gövde koşulların tamamıdır; verilmeyen avantaj önceki sürümden alınmaz. Yeni üyeler bu sürümle"
                            + " girer; var olan üyeler dönem sonuna kadar kendi sürümünde kalır.")
    @ApiResponse(
            responseCode = "200",
            description = "Yayınlandı; `current` yeni sürüm",
            headers = @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = TERMS_INVALID)
    @ApiResponse(responseCode = "404", description = NOT_MANAGED)
    @ApiResponse(
            responseCode = "409",
            description = "Plan kapatılmış (`MBR-BUS-0002`) ya da koşullar yürürlükteki sürümle aynı (`MBR-BUS-0003`)")
    ResponseEntity<PlanResponse> publish(
            @PathVariable UUID id,
            @Valid @RequestBody PlanTermsRequest request,
            ExpectedVersion expected,
            AuthenticatedUser user) {
        return withEtag(commands.publish(new PlanId(id), request.toDomain(), expected, requester(user)));
    }

    @PostMapping(path = "/{id}/close", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "closePlan",
            summary = "Planı kapatır",
            description = "Kapatılan plan listeden düşer, yeni üye almaz ve yeniden açılmaz.")
    @ApiResponse(
            responseCode = "200",
            description = "Kapatıldı",
            headers = @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = NOT_MANAGED)
    @ApiResponse(responseCode = "409", description = "Plan zaten kapatılmış (`MBR-BUS-0002`)")
    ResponseEntity<PlanResponse> close(@PathVariable UUID id, ExpectedVersion expected, AuthenticatedUser user) {
        return withEtag(commands.close(new PlanId(id), expected, requester(user)));
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listPlans",
            summary = "Açık planları sayfa sayfa listeler",
            description = "Eskiden yeniye; providerId verilirse yalnızca o sağlayıcınınkiler. mine=true: yalnızca"
                    + " kullanıcının kendi planları, kapatılmışlar dahil, yeniden eskiye; providerId'ye bakılmaz, sahip"
                    + " token'dan gelir. Sonraki sayfa için yanıttaki next değeri after olarak gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa plan")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    PlanPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after,
            @RequestParam(required = false) @Nullable UUID providerId,
            @Parameter(description = "true: yalnızca token'daki kullanıcının kendi planları, yeniden eskiye")
                    @RequestParam(defaultValue = "false")
                    boolean mine,
            AuthenticatedUser user) {
        PlanId cursor = after == null ? null : new PlanId(after);
        ProviderId provider = providerId == null ? null : new ProviderId(providerId);
        return PlanPageResponse.from(
                mine ? queries.listOwned(cursor, limit, requester(user)) : queries.list(provider, cursor, limit));
    }

    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "getPlan",
            summary = "Planı yürürlükteki sürümüyle döner",
            description = "Kapatılmış plan da okunur (`closedAt` dolu).")
    @ApiResponse(
            responseCode = "200",
            description = "Plan",
            headers = @Header(name = "ETag", description = ETAG, schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "404", description = "Plan yok (`MBR-BUS-0001`)")
    ResponseEntity<PlanResponse> get(@PathVariable UUID id) {
        return withEtag(queries.get(new PlanId(id)));
    }

    @GetMapping(path = "/{id}/versions", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listPlanVersions",
            summary = "Planın yayınlanmış sürümlerini döner",
            description = "Yeniden eskiye. Sonraki sayfa için yanıttaki next (sürüm numarası) after olarak gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa sürüm")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "404", description = "Plan yok (`MBR-BUS-0001`)")
    PlanVersionPageResponse versions(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable Integer after) {
        return PlanVersionPageResponse.from(queries.versions(new PlanId(id), after, limit));
    }

    @GetMapping(path = "/{id}/members", version = "1")
    @PreAuthorize("hasRole('PROVIDER')")
    @Operation(
            operationId = "listPlanMembers",
            summary = "Planın üyelerini döner",
            description =
                    "Yalnızca planın sahibi ve yönetici. Ayrılanlar dahil, yeniden eskiye; ilk ücreti alınmamış üyelik"
                            + " yok. Üyenin kim olduğu yazılmaz. Sonraki sayfa için yanıttaki next değeri after olarak gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa üye")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    @ApiResponse(responseCode = "404", description = NOT_MANAGED)
    MemberPageResponse members(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after,
            AuthenticatedUser user) {
        return MemberPageResponse.from(memberships.members(
                new PlanId(id), after == null ? null : new MembershipId(after), limit, requester(user)));
    }

    private static ResponseEntity<PlanResponse> withEtag(Plan plan) {
        return ResponseEntity.ok().eTag(etag(plan)).body(PlanResponse.from(plan));
    }

    private static String etag(Plan plan) {
        return ExpectedVersion.etag(plan.revision());
    }

    private static Requester requester(AuthenticatedUser user) {
        return new Requester(user.id(), user.isAdmin());
    }
}
