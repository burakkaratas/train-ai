package com.reservation.backoffice.adapter.in.ui;

import com.reservation.backoffice.application.Revenue;
import com.reservation.backoffice.application.port.out.Reports;
import com.reservation.platform.security.Roles;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.datepicker.DatePicker;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.PageTitle;
import com.vaadin.flow.router.Route;
import jakarta.annotation.security.RolesAllowed;
import java.io.Serial;
import java.time.Clock;
import java.time.LocalDate;

/** Bütün sağlayıcıların günlük net geliri (ADR-0083): okuma modelinden, {@code asOf}'uyla. */
@Route(value = "", layout = MainLayout.class)
@PageTitle("Gelir")
@RolesAllowed(Roles.ADMIN)
public final class RevenueView extends VerticalLayout {

    @Serial
    private static final long serialVersionUID = 1L;

    final DatePicker from = new DatePicker("İlk gün");
    final DatePicker to = new DatePicker("Son gün (hariç)");
    final Button load = new Button("Getir");
    final Grid<Revenue.Day> days = new Grid<>();
    final Span asOf = new Span();

    public RevenueView(Reports reports, Clock clock) {
        LocalDate today = LocalDate.now(clock);
        from.setValue(today.minusDays(30));
        to.setValue(today.plusDays(1));
        from.setId("from");
        to.setId("to");
        load.setId("load");
        asOf.setId("as-of");
        days.setId("days");
        days.addColumn(Revenue.Day::day).setHeader("Gün");
        days.addColumn(Revenue.Day::currency).setHeader("Para birimi");
        days.addColumn(Revenue.Day::net).setHeader("Net");
        days.addColumn(Revenue.Day::captured).setHeader("Alınan");
        days.addColumn(Revenue.Day::refunded).setHeader("İade");
        load.addClickListener(_ -> {
            Revenue revenue = reports.revenue(from.getValue(), to.getValue());
            days.setItems(revenue.days());
            asOf.setText(AsOf.label(revenue.asOf()));
        });
        add(new HorizontalLayout(from, to, load), asOf, days);
    }
}
