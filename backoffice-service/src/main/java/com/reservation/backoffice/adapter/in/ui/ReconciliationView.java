package com.reservation.backoffice.adapter.in.ui;

import com.reservation.backoffice.application.Reconciliation;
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
import java.util.List;

/**
 * Bir günün mutabakatı (ADR-0087), elle: günlük iş zaten her gece koşar; yönetici bir farkı gördükten sonra (alarm,
 * pano) düzeltilip düzeltilmediğine bakar.
 */
@Route(value = "reconciliation", layout = MainLayout.class)
@PageTitle("Mutabakat")
@RolesAllowed(Roles.ADMIN)
public final class ReconciliationView extends VerticalLayout {

    @Serial
    private static final long serialVersionUID = 1L;

    final DatePicker day = new DatePicker("Gün (UTC)");
    final Button reconcile = new Button("Karşılaştır");
    final Span summary = new Span();
    final Grid<Row> differences = new Grid<>();

    public ReconciliationView(Reports reports, Clock clock) {
        day.setValue(LocalDate.now(clock).minusDays(1));
        day.setId("day");
        reconcile.setId("reconcile");
        summary.setId("summary");
        differences.setId("differences");
        differences.addColumn(Row::source).setHeader("Kaynak");
        differences.addColumn(Row::status).setHeader("Durum");
        differences.addColumn(Row::currency).setHeader("Para birimi");
        differences.addColumn(Row::ownerCount).setHeader("Sahipte adet");
        differences.addColumn(Row::readModelCount).setHeader("Okuma modelinde adet");
        differences.addColumn(Row::ownerAmount).setHeader("Sahipte tutar");
        differences.addColumn(Row::readModelAmount).setHeader("Okuma modelinde tutar");
        reconcile.addClickListener(_ -> {
            Reconciliation result = reports.reconcile(day.getValue());
            summary.setText(summary(result));
            differences.setItems(rows(result));
        });
        add(new HorizontalLayout(day, reconcile), summary, differences);
    }

    private static String summary(Reconciliation result) {
        return result.day() + ": "
                + String.join(
                        ", ",
                        result.sources().stream()
                                .map(source -> source.source() + (source.matches() ? " uyuşuyor" : " uyuşmuyor"))
                                .toList());
    }

    private static List<Row> rows(Reconciliation result) {
        return result.sources().stream()
                .flatMap(
                        source -> source.differences().stream().map(difference -> new Row(source.source(), difference)))
                .toList();
    }

    /** Tablonun bir satırı: kaynağıyla bir fark. */
    record Row(String source, Reconciliation.Difference difference) {

        String status() {
            return difference.status();
        }

        String currency() {
            return difference.currency();
        }

        long ownerCount() {
            return difference.ownerCount();
        }

        long readModelCount() {
            return difference.readModelCount();
        }

        java.math.BigDecimal ownerAmount() {
            return difference.ownerAmount();
        }

        java.math.BigDecimal readModelAmount() {
            return difference.readModelAmount();
        }
    }
}
