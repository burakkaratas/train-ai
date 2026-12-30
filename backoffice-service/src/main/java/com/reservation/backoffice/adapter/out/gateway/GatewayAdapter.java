package com.reservation.backoffice.adapter.out.gateway;

import com.reservation.backoffice.adapter.out.gateway.GatewayClient.EventBody;
import com.reservation.backoffice.adapter.out.gateway.GatewayClient.EventsApi;
import com.reservation.backoffice.adapter.out.gateway.GatewayClient.InventoryAdminApi;
import com.reservation.backoffice.adapter.out.gateway.GatewayClient.MemberCountsBody;
import com.reservation.backoffice.adapter.out.gateway.GatewayClient.PlansApi;
import com.reservation.backoffice.adapter.out.gateway.GatewayClient.ReportsApi;
import com.reservation.backoffice.application.AuditEntry;
import com.reservation.backoffice.application.EventDetail;
import com.reservation.backoffice.application.MembershipFees;
import com.reservation.backoffice.application.MembershipSummary;
import com.reservation.backoffice.application.PlanDetail;
import com.reservation.backoffice.application.Reconciliation;
import com.reservation.backoffice.application.Revenue;
import com.reservation.backoffice.application.port.out.AuditTimeline;
import com.reservation.backoffice.application.port.out.Events;
import com.reservation.backoffice.application.port.out.Plans;
import com.reservation.backoffice.application.port.out.Reports;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.web.service.registry.ImportHttpServices;
import tools.jackson.databind.JsonNode;

/**
 * Dört port tek adreste: gateway (ADR-0089). Adres {@code spring.http.serviceclient.gateway.base-url}; zaman aşımı, hata
 * çevirisi, yeniden deneme ve devre kesici platformdan (ADR-0053, ADR-0069), servis istemcilerindeki gibi. Hata
 * {@code ApiCallException} olarak çıkar; karşı servisin kodu ve açıklaması içinde, ekran onu gösterir.
 */
@Component
@ImportHttpServices(
        group = "gateway",
        types = {ReportsApi.class, PlansApi.class, EventsApi.class, InventoryAdminApi.class})
class GatewayAdapter implements Reports, Plans, Events, AuditTimeline {

    /** Seçilen planın üyelerinden en yeni kaçı okunur; API'nin bir sayfadaki en büyüğü. */
    private static final int MEMBERS = 100;

    private final ReportsApi reports;
    private final PlansApi plans;
    private final EventsApi events;
    private final InventoryAdminApi inventoryAdmin;

    GatewayAdapter(ReportsApi reports, PlansApi plans, EventsApi events, InventoryAdminApi inventoryAdmin) {
        this.reports = reports;
        this.plans = plans;
        this.events = events;
        this.inventoryAdmin = inventoryAdmin;
    }

    @Override
    public Revenue revenue(LocalDate from, LocalDate to) {
        var body = reports.revenue(from, to);
        return new Revenue(
                body.days().stream()
                        .map(day ->
                                new Revenue.Day(day.day(), day.currency(), day.net(), day.captured(), day.refunded()))
                        .toList(),
                body.asOf());
    }

    @Override
    public MembershipSummary memberships(LocalDate from, LocalDate to) {
        var body = reports.memberships(from, to);
        return new MembershipSummary(
                members(body.total()),
                body.plans().stream()
                        .map(plan -> new MembershipSummary.PlanMembers(plan.planId(), members(plan.members())))
                        .toList(),
                body.asOf());
    }

    @Override
    public MembershipFees membershipFees(LocalDate from, LocalDate to) {
        var body = reports.membershipRevenue(from, to);
        return new MembershipFees(
                body.days().stream()
                        .map(day -> new MembershipFees.Day(day.day(), day.currency(), day.amount(), day.payments()))
                        .toList(),
                body.asOf());
    }

    @Override
    public PlanDetail plan(UUID planId) {
        var plan = plans.find(planId);
        return new PlanDetail(
                plan.id(),
                plan.providerId(),
                plan.name(),
                plan.closedAt(),
                plans.members(planId, MEMBERS).items().stream()
                        .map(member -> new PlanDetail.Member(
                                member.id(),
                                member.status(),
                                member.planVersion(),
                                member.startedAt(),
                                member.validUntil(),
                                member.cancelRequested()))
                        .toList());
    }

    @Override
    public Reconciliation reconcile(LocalDate day) {
        var body = reports.reconcile(day);
        return new Reconciliation(
                body.day(),
                body.sources().stream()
                        .map(source -> new Reconciliation.Source(
                                source.source(),
                                source.matches(),
                                source.differences().stream()
                                        .map(difference -> new Reconciliation.Difference(
                                                difference.status(),
                                                difference.currency(),
                                                difference.ownerCount(),
                                                difference.readModelCount(),
                                                difference.ownerAmount(),
                                                difference.readModelAmount()))
                                        .toList()))
                        .toList());
    }

    @Override
    public EventDetail find(UUID id) {
        return detail(events.find(id));
    }

    @Override
    public EventDetail publish(UUID id, long version) {
        return detail(events.publish(id, etag(version)));
    }

    @Override
    public EventDetail cancel(UUID id, long version) {
        return detail(events.cancel(id, etag(version)));
    }

    @Override
    public List<AuditEntry> ofEvent(UUID eventId) {
        return inventoryAdmin.auditEvents("event", eventId.toString()).stream()
                .map(event -> new AuditEntry(
                        event.occurredAt(),
                        event.actorName(),
                        event.action(),
                        event.outcome(),
                        event.errorCode(),
                        json(event.before()),
                        json(event.after())))
                .toList();
    }

    private static MembershipSummary.Members members(MemberCountsBody counts) {
        return new MembershipSummary.Members(
                counts.current(), counts.pastDue(), counts.leaving(), counts.joined(), counts.left(), counts.churn());
    }

    /** Sürüm ETag'i tırnak içinde (ADR-0028): {@code "3"}. */
    private static String etag(long version) {
        return "\"" + version + "\"";
    }

    private static EventDetail detail(EventBody body) {
        return new EventDetail(
                body.id(),
                body.providerId(),
                body.name(),
                body.startsAt(),
                body.endsAt(),
                body.status(),
                body.version());
    }

    /** JSON'daki {@code null}, Jackson'da {@code NullNode} olarak gelir; ekranda "null" metni değil, boş hücre olur. */
    private static @Nullable String json(@Nullable JsonNode node) {
        return node == null || node.isNull() ? null : node.toString();
    }
}
