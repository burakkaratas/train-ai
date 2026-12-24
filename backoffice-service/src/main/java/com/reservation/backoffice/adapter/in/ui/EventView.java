package com.reservation.backoffice.adapter.in.ui;

import com.reservation.backoffice.application.AuditEntry;
import com.reservation.backoffice.application.EventDetail;
import com.reservation.backoffice.application.port.out.AuditTimeline;
import com.reservation.backoffice.application.port.out.Events;
import com.reservation.platform.security.Roles;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.html.H3;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.router.PageTitle;
import com.vaadin.flow.router.Route;
import jakarta.annotation.security.RolesAllowed;
import java.io.Serial;
import java.time.Clock;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

/**
 * Tek etkinlik: sahibindeki durumu, yönetici komutları ve denetim kaydı. Komuttan sonraki ekran sahibin yanıtıdır
 * (read-your-writes); okuma modeli dakikada bir yenilenir, beklenmez. Zaman çizelgesi her komuttan sonra yeniden okunur:
 * yöneticinin kendi işlemi en üstte görünür (ADR-0088).
 */
@Route(value = "events", layout = MainLayout.class)
@PageTitle("Etkinlik")
@RolesAllowed(Roles.ADMIN)
public final class EventView extends VerticalLayout {

    @Serial
    private static final long serialVersionUID = 1L;

    final TextField eventId = new TextField("Etkinlik kimliği");
    final Button find = new Button("Getir");
    final Span detail = new Span();
    final Span source = new Span();
    final Button publish = new Button("Yayınla");
    final Button cancel = new Button("İptal et");
    final Grid<AuditEntry> timeline = new Grid<>();

    // Vaadin bileşenleri Serializable; oturum hiç serileştirilmez (tek kopya, ADR-0089), bean'ler transient.
    private final transient AuditTimeline audit;
    private final transient Clock clock;
    private transient @Nullable EventDetail current;

    public EventView(Events events, AuditTimeline audit, Clock clock) {
        this.audit = audit;
        this.clock = clock;
        eventId.setId("event-id");
        eventId.setWidth("24em");
        find.setId("find");
        detail.setId("detail");
        source.setId("source");
        publish.setId("publish");
        cancel.setId("cancel");
        timeline.setId("timeline");
        timeline.addColumn(AuditEntry::occurredAt).setHeader("An (UTC)");
        timeline.addColumn(AuditEntry::actorName).setHeader("Kim");
        timeline.addColumn(AuditEntry::action).setHeader("İşlem");
        timeline.addColumn(AuditEntry::outcome).setHeader("Sonuç");
        timeline.addColumn(entry -> entry.errorCode() == null ? "" : entry.errorCode())
                .setHeader("Hata kodu");
        timeline.addColumn(entry -> change(entry)).setHeader("Önce → sonra");
        eventId.setErrorMessage("Kimlik bir UUID olmalı");
        find.addClickListener(_ -> {
            UUID id = parse(eventId.getValue());
            eventId.setInvalid(id == null);
            show(id == null ? null : events.find(id));
        });
        publish.addClickListener(_ -> command(current -> events.publish(current.id(), current.version())));
        cancel.addClickListener(_ -> command(current -> events.cancel(current.id(), current.version())));
        show(null);
        add(
                new HorizontalLayout(eventId, find),
                detail,
                source,
                new HorizontalLayout(publish, cancel),
                new H3("Denetim kaydı"),
                timeline);
    }

    /** Komut ekrandaki sürümle gider; arada biri değiştirdiyse sahip 409 döner, ekran eskisini göstermeye devam eder. */
    private void command(UnaryOperator<EventDetail> command) {
        if (current != null) {
            show(command.apply(current));
        }
    }

    private void show(@Nullable EventDetail event) {
        current = event;
        publish.setEnabled(event != null && event.publishable());
        cancel.setEnabled(event != null && event.cancellable());
        if (event == null) {
            detail.setText("");
            source.setText("");
            timeline.setItems();
            return;
        }
        detail.setText(event.name() + " · " + event.status() + " · sürüm " + event.version() + " · " + event.startsAt()
                + " → " + event.endsAt());
        source.setText(AsOf.source(clock.instant()));
        timeline.setItems(audit.ofEvent(event.id()));
    }

    private static @Nullable UUID parse(String text) {
        try {
            return UUID.fromString(text.strip());
        } catch (IllegalArgumentException notAUuid) {
            return null;
        }
    }

    private static String change(AuditEntry entry) {
        if (entry.before() == null && entry.after() == null) {
            return "";
        }
        return (entry.before() == null ? "—" : entry.before()) + " → " + (entry.after() == null ? "—" : entry.after());
    }
}
