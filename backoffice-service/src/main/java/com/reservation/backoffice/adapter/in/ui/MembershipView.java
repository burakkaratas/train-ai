package com.reservation.backoffice.adapter.in.ui;

import com.reservation.backoffice.application.MembershipFees;
import com.reservation.backoffice.application.MembershipSummary;
import com.reservation.backoffice.application.MembershipSummary.Members;
import com.reservation.backoffice.application.MembershipSummary.PlanMembers;
import com.reservation.backoffice.application.PlanDetail;
import com.reservation.backoffice.application.port.out.Plans;
import com.reservation.backoffice.application.port.out.Reports;
import com.reservation.platform.security.Roles;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.datepicker.DatePicker;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.H3;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.PageTitle;
import com.vaadin.flow.router.Route;
import jakarta.annotation.security.RolesAllowed;
import java.io.Serial;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * Bütün sağlayıcıların üyelikleri (ADR-0107): üye sayıları ve plan geliri okuma modelinden, seçilen planın adı ve üyeleri
 * sahibinden. Plan geliri rezervasyon gelirinden ({@link RevenueView}) ayrı durur.
 */
@Route(value = "memberships", layout = MainLayout.class)
@PageTitle("Üyelikler")
@RolesAllowed(Roles.ADMIN)
public final class MembershipView extends VerticalLayout {

    @Serial
    private static final long serialVersionUID = 1L;

    final DatePicker from = new DatePicker("İlk gün");
    final DatePicker to = new DatePicker("Son gün (hariç)");
    final Button load = new Button("Getir");
    final Span total = new Span();
    final Span asOf = new Span();
    final Grid<PlanMembers> plans = new Grid<>();
    final Span plan = new Span();
    final Grid<PlanDetail.Member> members = new Grid<>();
    final Grid<MembershipFees.Day> fees = new Grid<>();
    final Span feesAsOf = new Span();

    public MembershipView(Reports reports, Plans owner, Clock clock) {
        LocalDate today = LocalDate.now(clock);
        from.setValue(today.minusDays(30));
        to.setValue(today.plusDays(1));
        from.setId("from");
        to.setId("to");
        load.setId("load");
        total.setId("total");
        asOf.setId("as-of");
        plan.setId("plan");
        feesAsOf.setId("fees-as-of");
        planColumns();
        memberColumns();
        feeColumns();
        load.addClickListener(_ -> {
            show(reports.memberships(from.getValue(), to.getValue()));
            MembershipFees taken = reports.membershipFees(from.getValue(), to.getValue());
            fees.setItems(taken.days());
            feesAsOf.setText(AsOf.label(taken.asOf()));
        });
        plans.addItemClickListener(click -> show(owner.plan(click.getItem().planId())));
        add(
                new HorizontalLayout(from, to, load),
                total,
                asOf,
                plans,
                new H3("Seçilen planın üyeleri"),
                plan,
                members,
                new H3("Plan geliri"),
                feesAsOf,
                fees);
    }

    private void planColumns() {
        plans.setId("plans");
        plans.addColumn(PlanMembers::planId).setHeader("Plan");
        plans.addColumn(row -> row.members().current()).setHeader("Üye");
        plans.addColumn(row -> row.members().pastDue()).setHeader("Ücreti geciken");
        plans.addColumn(row -> row.members().leaving()).setHeader("Ayrılacak");
        plans.addColumn(row -> row.members().joined()).setHeader("Katılan");
        plans.addColumn(row -> row.members().left()).setHeader("Ayrılan");
        plans.addColumn(row -> percent(row.members().churn())).setHeader("Ayrılma oranı");
    }

    private void memberColumns() {
        members.setId("members");
        members.addColumn(PlanDetail.Member::id).setHeader("Üyelik numarası");
        members.addColumn(PlanDetail.Member::status).setHeader("Durum");
        members.addColumn(PlanDetail.Member::planVersion).setHeader("Plan sürümü");
        members.addColumn(member -> member.startedAt() == null ? "" : member.startedAt())
                .setHeader("Başlangıç (UTC)");
        members.addColumn(member -> member.validUntil() == null ? "" : member.validUntil())
                .setHeader("Dönem sonu (UTC)");
        members.addColumn(member -> member.cancelRequested() ? "istendi" : "").setHeader("İptal");
    }

    private void feeColumns() {
        fees.setId("fees");
        fees.addColumn(MembershipFees.Day::day).setHeader("Gün");
        fees.addColumn(MembershipFees.Day::currency).setHeader("Para birimi");
        fees.addColumn(MembershipFees.Day::amount).setHeader("Alınan");
        fees.addColumn(MembershipFees.Day::payments).setHeader("Ücret sayısı");
    }

    private void show(MembershipSummary summary) {
        Members all = summary.total();
        total.setText(all.current() + " üye · " + all.joined() + " katılan · " + all.left() + " ayrılan · ayrılma "
                + percent(all.churn()));
        asOf.setText(AsOf.label(summary.asOf()));
        plans.setItems(summary.plans());
        plan.setText("Üyelerini görmek için listeden bir plan seçin");
        members.setItems();
    }

    private void show(PlanDetail detail) {
        plan.setText(detail.name() + (detail.closedAt() == null ? "" : " (kapalı)") + " · sağlayıcı "
                + detail.providerId() + " · en yeni " + detail.members().size() + " üyelik");
        members.setItems(detail.members());
    }

    /** Başta üye yoksa oran da yok: 0 yazılsa "kimse ayrılmadı" diye okunurdu. */
    private static String percent(@Nullable Double ratio) {
        return ratio == null ? "—" : String.format(Locale.ROOT, "%%%.1f", ratio * 100);
    }
}
