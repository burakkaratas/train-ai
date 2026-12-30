package com.reservation.membership.adapter.in.web;

import com.reservation.membership.application.port.in.MembershipCommands;
import com.reservation.membership.application.port.in.MembershipQueries;
import com.reservation.membership.domain.Contact;
import com.reservation.membership.domain.Membership;
import com.reservation.membership.domain.MembershipId;
import com.reservation.membership.domain.PlanId;
import com.reservation.platform.idempotency.IdempotencyKey;
import com.reservation.platform.idempotency.IdempotentRequests;
import com.reservation.platform.idempotency.IdempotentRequests.Outcome;
import com.reservation.platform.security.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.util.UUID;
import java.util.function.Supplier;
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
 * Müşterinin üyeliklerinin REST API'si, sürüm 1 (ADR-0104). Ücret olaylarla alınır: üye olma ve yeniden ödeme 202 döner,
 * sonuç üyeliğin kendisinden okunur (rezervasyonun ödemesi gibi, ADR-0074).
 */
@Tag(name = "memberships", description = "Üyelik: plana üye olma, ücretin ödenmesi, iptal")
@RestController
@RequestMapping("/api/v{version}/memberships")
class MembershipController {

    /** Yanıt tekrarlanan bir isteğin: iş yeniden yapılmadı. */
    static final String REPLAYED = "Idempotent-Replayed";

    private static final String BODY_OR_KEY_INVALID =
            "Gövde geçersiz (`PLT-VAL-0001`), Idempotency-Key yok ya da geçersiz (`PLT-VAL-0011`)";

    private static final String NOT_FOUND = "Üyelik yok ya da başkasının (`MBR-BUS-0007`)";

    private final MembershipCommands commands;
    private final MembershipQueries queries;
    private final IdempotentRequests idempotent;

    MembershipController(MembershipCommands commands, MembershipQueries queries, IdempotentRequests idempotent) {
        this.commands = commands;
        this.queries = queries;
        this.idempotent = idempotent;
    }

    @PostMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "subscribe",
            summary = "Plana üye olur ve ücretini öder",
            description =
                    "Ödeme beklemeden kabul edilir (202): üyelik PENDING_PAYMENT açılır, sonuç üyeliğin kendisinden okunur"
                            + " (GET, `Location`). Para alınırsa ACTIVE; alınamazsa PENDING_PAYMENT kalır, nedeni"
                            + " `paymentFailure`'da, `payBy`'a kadar yeniden denenir. Aynı Idempotency-Key ile tekrarlanan istek"
                            + " aynı üyeliği döner (`Idempotent-Replayed: true`), para yeniden alınmaz.")
    @ApiResponse(
            responseCode = "202",
            description = "Üyelik açıldı, ücreti istendi; sonucu `Location`'dan sorgulayın",
            headers = @Header(name = "Location", description = "Üyeliğin adresi", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = BODY_OR_KEY_INVALID)
    @ApiResponse(responseCode = "404", description = "Plan yok (`MBR-BUS-0001`)")
    @ApiResponse(
            responseCode = "409",
            description =
                    "Plan kapatılmış (`MBR-BUS-0004`), yeni sürümü yayınlanmış (`MBR-BUS-0005`) ya da bu sağlayıcıda"
                            + " açık bir üyeliğiniz var (`MBR-BUS-0006`)")
    ResponseEntity<MembershipResponse> subscribe(
            @Valid @RequestBody SubscribeRequest request, IdempotencyKey key, AuthenticatedUser user) {
        return accepted(
                "membership-subscribe:",
                key,
                request,
                user,
                () -> commands.subscribe(
                        new PlanId(request.planId()),
                        request.planVersion(),
                        request.paymentMethod(),
                        user.id(),
                        new Contact(user.email(), user.locale())));
    }

    @PostMapping(path = "/{id}/payment", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "retryMembershipPayment",
            summary = "Alınamayan ücreti yeniden öder",
            description =
                    "İlk ücret (PENDING_PAYMENT) ya da yenileme ücreti (PAST_DUE), `payBy`'a kadar. Yeni bir Idempotency-Key ile"
                            + " gönderilir; sonuç üyeliğin kendisinden okunur.")
    @ApiResponse(
            responseCode = "202",
            description = "Ücret istendi; sonucu `Location`'dan sorgulayın",
            headers = @Header(name = "Location", description = "Üyeliğin adresi", schema = @Schema(type = "string")))
    @ApiResponse(responseCode = "400", description = BODY_OR_KEY_INVALID)
    @ApiResponse(responseCode = "404", description = NOT_FOUND)
    @ApiResponse(
            responseCode = "409",
            description = "Ödeme beklenmiyor: sürüyor, alındı ya da süresi doldu (`MBR-BUS-0008`)")
    ResponseEntity<MembershipResponse> retryPayment(
            @PathVariable UUID id,
            @Valid @RequestBody PaymentMethodRequest request,
            IdempotencyKey key,
            AuthenticatedUser user) {
        return accepted(
                "membership-payment:",
                key,
                new PaymentAttempt(id, request.paymentMethod()),
                user,
                () -> commands.retryPayment(new MembershipId(id), request.paymentMethod(), user.id()));
    }

    @PostMapping(path = "/{id}/cancel", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "cancelMembership",
            summary = "Üyeliği iptal eder",
            description =
                    "ACTIVE üyelik dönem sonuna (`validUntil`) kadar sürer ve yenilenmez; iptal geri alınmaz. Ücreti"
                            + " alınmamış üyelik hemen kapanır. Durumla tekrarlanabilir: iptali istenmiş üyelik olduğu gibi döner.")
    @ApiResponse(responseCode = "200", description = "İptal istendi ya da üyelik kapandı")
    @ApiResponse(responseCode = "404", description = NOT_FOUND)
    @ApiResponse(responseCode = "409", description = "Ödeme sürüyor ya da üyelik kapanmış (`MBR-BUS-0009`)")
    MembershipResponse cancel(@PathVariable UUID id, AuthenticatedUser user) {
        return MembershipResponse.from(commands.cancel(new MembershipId(id), user.id()));
    }

    @GetMapping(version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(
            operationId = "listMemberships",
            summary = "Kullanıcının üyeliklerini döner",
            description = "Kapanmışlar dahil, yeniden eskiye. Sonraki sayfa için yanıttaki next değeri after olarak"
                    + " gönderilir.")
    @ApiResponse(responseCode = "200", description = "Bir sayfa üyelik")
    @ApiResponse(responseCode = "400", description = "limit 1 ile 100 arasında değil (`PLT-VAL-0001`)")
    MembershipPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit,
            @RequestParam(required = false) @Nullable UUID after,
            AuthenticatedUser user) {
        return MembershipPageResponse.from(
                queries.list(user.id(), after == null ? null : new MembershipId(after), limit));
    }

    @GetMapping(path = "/{id}", version = "1")
    @PreAuthorize("hasRole('CUSTOMER')")
    @Operation(operationId = "getMembership", summary = "Üyeliği döner")
    @ApiResponse(responseCode = "200", description = "Üyelik")
    @ApiResponse(responseCode = "404", description = NOT_FOUND)
    MembershipResponse get(@PathVariable UUID id, AuthenticatedUser user) {
        return MembershipResponse.from(queries.get(new MembershipId(id), user.id()));
    }

    /** Anahtarla saklanan isteğin özeti: üyelik de içinde, aynı anahtar başka üyelikte kullanılamaz. */
    private record PaymentAttempt(UUID membershipId, String paymentMethod) {}

    /** İş anahtarla bir kez yapılır; yanıt üyeliğin şimdiki hâli. */
    private ResponseEntity<MembershipResponse> accepted(
            String scope, IdempotencyKey key, Object request, AuthenticatedUser user, Supplier<Membership> work) {
        Outcome<MembershipId> outcome = idempotent.run(
                scope + user.id(),
                key,
                request,
                MembershipId.class,
                () -> work.get().id());
        MembershipResponse body = MembershipResponse.from(queries.get(outcome.value(), user.id()));
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/v1/memberships/{id}")
                .buildAndExpand(body.id())
                .toUri();
        ResponseEntity.BodyBuilder accepted = ResponseEntity.accepted().location(location);
        if (outcome.replayed()) {
            accepted.header(REPLAYED, "true");
        }
        return accepted.body(body);
    }
}
