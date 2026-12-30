package com.reservation.backoffice.adapter.out.gateway;

import com.reservation.platform.security.ReservationLogin;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.security.oauth2.client.annotation.ClientRegistrationId;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;
import tools.jackson.databind.JsonNode;

/**
 * Gateway'deki API'ler (ADR-0089), kullanıcının token'ıyla: {@link ClientRegistrationId} oturumdaki access token'ı
 * ekler (token relay). Gateway ve servis token'ı yeniden doğrular, rolü ve sahipliği kendileri denetler; backoffice'in
 * kendi yetki kararı yok. Yanıt tipleri yalnızca okunan alanlar: servis yeni alan eklerse bu taraf kırılmaz
 * (ADR-0071).
 */
interface GatewayClient {

    @HttpExchange("/api/v1/reports")
    @ClientRegistrationId(ReservationLogin.REGISTRATION_ID)
    interface ReportsApi {

        @GetExchange("/revenue")
        RevenueBody revenue(
                @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
                @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to);

        @GetExchange("/memberships")
        MembershipsBody memberships(
                @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
                @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to);

        @GetExchange("/membership-revenue")
        MembershipRevenueBody membershipRevenue(
                @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate from,
                @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate to);

        @PostExchange("/reconciliations")
        ReconciliationBody reconcile(@RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate day);
    }

    @HttpExchange("/api/v1/plans")
    @ClientRegistrationId(ReservationLogin.REGISTRATION_ID)
    interface PlansApi {

        @GetExchange("/{id}")
        PlanBody find(@PathVariable UUID id);

        @GetExchange("/{id}/members")
        MembersBody members(@PathVariable UUID id, @RequestParam int limit);
    }

    @HttpExchange("/api/v1/events")
    @ClientRegistrationId(ReservationLogin.REGISTRATION_ID)
    interface EventsApi {

        @GetExchange("/{id}")
        EventBody find(@PathVariable UUID id);

        @PostExchange("/{id}/publish")
        EventBody publish(@PathVariable UUID id, @RequestHeader("If-Match") String version);

        @PostExchange("/{id}/cancel")
        EventBody cancel(@PathVariable UUID id, @RequestHeader("If-Match") String version);
    }

    /** Sahip servisin yönetici API'si gateway'de servisin adıyla (ADR-0089): inventory'nin kaydı. */
    @HttpExchange("/api/v1/admin/inventory")
    @ClientRegistrationId(ReservationLogin.REGISTRATION_ID)
    interface InventoryAdminApi {

        @GetExchange("/audit-events")
        List<AuditEventBody> auditEvents(@RequestParam String targetType, @RequestParam String targetId);
    }

    record RevenueBody(List<RevenueDayBody> days, @Nullable Instant asOf) {}

    record RevenueDayBody(LocalDate day, String currency, BigDecimal net, long captured, long refunded) {}

    record MembershipsBody(
            MemberCountsBody total,
            List<PlanMembersBody> plans,
            @Nullable Instant asOf) {}

    record PlanMembersBody(UUID planId, MemberCountsBody members) {}

    record MemberCountsBody(
            long current,
            long pastDue,
            long leaving,
            long joined,
            long left,
            @Nullable Double churn) {}

    record MembershipRevenueBody(
            List<MembershipRevenueDayBody> days, @Nullable Instant asOf) {}

    record MembershipRevenueDayBody(LocalDate day, String currency, BigDecimal amount, long payments) {}

    record PlanBody(
            UUID id, UUID providerId, String name, @Nullable Instant closedAt) {}

    record MembersBody(List<MemberBody> items) {}

    record MemberBody(
            UUID id,
            String status,
            int planVersion,
            @Nullable Instant startedAt,
            @Nullable Instant validUntil,
            boolean cancelRequested) {}

    record ReconciliationBody(LocalDate day, List<SourceBody> sources) {}

    record SourceBody(String source, boolean matches, List<DifferenceBody> differences) {}

    record DifferenceBody(
            String status,
            String currency,
            long ownerCount,
            long readModelCount,
            BigDecimal ownerAmount,
            BigDecimal readModelAmount) {}

    record EventBody(
            UUID id, UUID providerId, String name, Instant startsAt, Instant endsAt, String status, long version) {}

    record AuditEventBody(
            Instant occurredAt,
            String actorName,
            String action,
            String outcome,
            @Nullable String errorCode,
            @Nullable JsonNode before,
            @Nullable JsonNode after) {}
}
