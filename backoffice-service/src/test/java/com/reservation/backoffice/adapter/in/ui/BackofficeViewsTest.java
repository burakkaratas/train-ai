package com.reservation.backoffice.adapter.in.ui;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import com.vaadin.browserless.SpringBrowserlessTest;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.grid.GridTester;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.textfield.TextField;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Görünümler tarayıcısız (ADR-0089): Vaadin'in sunucu tarafı test motoru bileşenleri Java'dan sürer; tarayıcı, sunucu,
 * Keycloak yok. Portlar Mockito: gateway'e giden çağrı adaptörün testinde (GatewayAdapterIT). Saat sabit.
 */
@SpringBootTest
@WithOidcAdmin
class BackofficeViewsTest extends SpringBrowserlessTest {

    private static final Instant NOW = Instant.parse("2026-12-24T09:15:00Z");
    private static final UUID EVENT = UUID.fromString("5a1d0f3e-3c1b-4d7e-9f2a-0b1c2d3e4f50");

    @MockitoBean
    Reports reports;

    @MockitoBean
    Plans plans;

    @MockitoBean
    Events events;

    @MockitoBean
    AuditTimeline audit;

    /** Saat sabit: uygulamanın saatinin önüne geçer (@Primary). */
    @TestConfiguration(proxyBeanMethods = false)
    static class FixedClock {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Test
    void theBarShowsTheSignedInUser() {
        navigate(RevenueView.class);

        assertThat(find(Span.class).withId("current-user").single().getText()).isEqualTo("ada");
    }

    @Test
    void revenueShowsTheDaysAndTheMomentOfTheData() {
        when(reports.revenue(LocalDate.parse("2026-11-24"), LocalDate.parse("2026-12-25")))
                .thenReturn(new Revenue(
                        List.of(new Revenue.Day(LocalDate.parse("2026-12-23"), "TRY", new BigDecimal("150.00"), 2, 1)),
                        Instant.parse("2026-12-24T09:12:03Z")));
        navigate(RevenueView.class);

        test(find(Button.class).withId("load").single()).click();

        assertThat(grid("days").size()).isEqualTo(1);
        assertThat(find(Span.class).withId("as-of").single().getText()).isEqualTo("Veri 09:12:03 UTC itibarıyla");
    }

    @Test
    void revenueSaysWhenTheReadModelHasNotRefreshedYet() {
        when(reports.revenue(LocalDate.parse("2026-11-24"), LocalDate.parse("2026-12-25")))
                .thenReturn(new Revenue(List.of(), null));
        navigate(RevenueView.class);

        test(find(Button.class).withId("load").single()).click();

        assertThat(find(Span.class).withId("as-of").single().getText()).isEqualTo("Okuma modeli henüz yenilenmedi");
    }

    /** Sayılar ve plan geliri okuma modelinden; plan seçilince adı ve üyeleri sahibinden. */
    @Test
    void membershipsShowTheCountsTheFeesAndTheMembersOfTheChosenPlan() {
        LocalDate from = LocalDate.parse("2026-11-24");
        LocalDate to = LocalDate.parse("2026-12-25");
        UUID plan = UUID.fromString("0193f0a0-0000-7000-8000-000000000061");
        UUID provider = UUID.fromString("0b9e0a3c-7a51-4a8b-9a77-1f2e3d4c5b6a");
        var counts = new MembershipSummary.Members(40, 2, 3, 12, 4, 0.125);
        when(reports.memberships(from, to))
                .thenReturn(new MembershipSummary(
                        counts,
                        List.of(new MembershipSummary.PlanMembers(plan, counts)),
                        Instant.parse("2026-12-24T09:12:03Z")));
        when(reports.membershipFees(from, to))
                .thenReturn(new MembershipFees(
                        List.of(new MembershipFees.Day(
                                LocalDate.parse("2026-12-23"), "TRY", new BigDecimal("1798.80"), 12)),
                        Instant.parse("2026-12-24T09:10:00Z")));
        when(plans.plan(plan))
                .thenReturn(new PlanDetail(
                        plan,
                        provider,
                        "Altın",
                        null,
                        List.of(new PlanDetail.Member(
                                EVENT, "ACTIVE", 2, NOW, Instant.parse("2027-01-24T09:15:00Z"), true))));
        navigate(MembershipView.class);

        test(find(Button.class).withId("load").single()).click();

        assertThat(find(Span.class).withId("total").single().getText())
                .isEqualTo("40 üye · 12 katılan · 4 ayrılan · ayrılma %12.5");
        assertThat(find(Span.class).withId("as-of").single().getText()).isEqualTo("Veri 09:12:03 UTC itibarıyla");
        assertThat(find(Span.class).withId("fees-as-of").single().getText()).isEqualTo("Veri 09:10:00 UTC itibarıyla");
        assertThat(grid("fees").getCellText(0, 2)).isEqualTo("1798.80");
        assertThat(grid("members").size()).isZero();

        grid("plans").clickRow(0);

        assertThat(find(Span.class).withId("plan").single().getText())
                .isEqualTo("Altın · sağlayıcı " + provider + " · en yeni 1 üyelik");
        assertThat(grid("members").getCellText(0, 1)).isEqualTo("ACTIVE");
        assertThat(grid("members").getCellText(0, 5)).isEqualTo("istendi");
    }

    /** Aralığın başında üye yoksa oran yazılmaz: %0 "kimse ayrılmadı" demek olurdu. */
    @Test
    void membershipsWithoutMembersAtTheStartHaveNoChurn() {
        when(reports.memberships(LocalDate.parse("2026-11-24"), LocalDate.parse("2026-12-25")))
                .thenReturn(new MembershipSummary(new MembershipSummary.Members(0, 0, 0, 0, 0, null), List.of(), null));
        when(reports.membershipFees(LocalDate.parse("2026-11-24"), LocalDate.parse("2026-12-25")))
                .thenReturn(new MembershipFees(List.of(), null));
        navigate(MembershipView.class);

        test(find(Button.class).withId("load").single()).click();

        assertThat(find(Span.class).withId("total").single().getText()).endsWith("ayrılma —");
        assertThat(find(Span.class).withId("as-of").single().getText()).isEqualTo("Okuma modeli henüz yenilenmedi");
    }

    /** Kapalı planın üyeleri de okunur; sahibin boş verdiği tarih "null" diye yazılmaz. */
    @Test
    void aClosedPlanIsMarkedAndMissingDatesStayEmpty() {
        LocalDate from = LocalDate.parse("2026-11-24");
        LocalDate to = LocalDate.parse("2026-12-25");
        UUID plan = UUID.fromString("0193f0a0-0000-7000-8000-000000000062");
        var counts = new MembershipSummary.Members(1, 0, 0, 0, 0, 0.0);
        when(reports.memberships(from, to))
                .thenReturn(
                        new MembershipSummary(counts, List.of(new MembershipSummary.PlanMembers(plan, counts)), NOW));
        when(reports.membershipFees(from, to)).thenReturn(new MembershipFees(List.of(), NOW));
        when(plans.plan(plan))
                .thenReturn(new PlanDetail(
                        plan,
                        EVENT,
                        "Gümüş",
                        NOW,
                        List.of(new PlanDetail.Member(EVENT, "PAST_DUE", 1, null, null, false))));
        navigate(MembershipView.class);
        test(find(Button.class).withId("load").single()).click();

        grid("plans").clickRow(0);

        assertThat(find(Span.class).withId("plan").single().getText()).startsWith("Gümüş (kapalı) · ");
        assertThat(grid("members").getCellText(0, 3)).isEmpty();
        assertThat(grid("members").getCellText(0, 4)).isEmpty();
        assertThat(grid("members").getCellText(0, 5)).isEmpty();
    }

    @Test
    void reconciliationListsEveryDifferenceWithItsSource() {
        var difference = new Reconciliation.Difference(
                "CONFIRMED", "TRY", 42, 41, new BigDecimal("31500.00"), new BigDecimal("30750.00"));
        when(reports.reconcile(LocalDate.parse("2026-12-23")))
                .thenReturn(new Reconciliation(
                        LocalDate.parse("2026-12-23"),
                        List.of(
                                new Reconciliation.Source("booking", false, List.of(difference)),
                                new Reconciliation.Source("payment", true, List.of()))));
        navigate(ReconciliationView.class);

        test(find(Button.class).withId("reconcile").single()).click();

        assertThat(find(Span.class).withId("summary").single().getText())
                .isEqualTo("2026-12-23: booking uyuşmuyor, payment uyuşuyor");
        var rows = grid("differences");
        assertThat(rows.size()).isEqualTo(1);
        assertThat(rows.getRow(0)).isEqualTo(new ReconciliationView.Row("booking", difference));
    }

    /**
     * Komut ekrandaki sürümle gider; ekran sahibin yanıtını gösterir (read-your-writes) ve zaman çizelgesini yeniden
     * okur. Yayınlanan etkinlik bir daha yayınlanamaz: düğme kapanır.
     */
    @Test
    void publishSendsTheShownVersionAndShowsTheOwnersAnswer() {
        when(events.find(EVENT)).thenReturn(event("DRAFT", 3));
        when(events.publish(EVENT, 3)).thenReturn(event("PUBLISHED", 4));
        when(audit.ofEvent(EVENT))
                .thenReturn(List.of())
                .thenReturn(List.of(new AuditEntry(
                        NOW,
                        "ada",
                        "event.publish",
                        "success",
                        null,
                        "{\"status\":\"DRAFT\"}",
                        "{\"status\":\"PUBLISHED\"}")));
        navigate(EventView.class);
        test(find(TextField.class).withId("event-id").single()).setValue(" " + EVENT + " ");
        test(find(Button.class).withId("find").single()).click();
        assertThat(find(Button.class).withId("publish").single().isEnabled()).isTrue();

        test(find(Button.class).withId("publish").single()).click();

        verify(events).publish(EVENT, 3);
        assertThat(find(Span.class).withId("detail").single().getText()).contains("PUBLISHED · sürüm 4");
        assertThat(find(Span.class).withId("source").single().getText()).isEqualTo("Sahip servisten, 09:15:00 UTC");
        assertThat(find(Button.class).withId("publish").single().isEnabled()).isFalse();
        assertThat(find(Button.class).withId("cancel").single().isEnabled()).isTrue();
        verify(audit, times(2)).ofEvent(EVENT);
        var timeline = grid("timeline");
        assertThat(timeline.size()).isEqualTo(1);
        assertThat(timeline.getCellText(0, 5)).isEqualTo("{\"status\":\"DRAFT\"} → {\"status\":\"PUBLISHED\"}");
    }

    @Test
    void aCancelledEventOffersNoCommand() {
        when(events.find(EVENT)).thenReturn(event("PUBLISHED", 4));
        when(events.cancel(EVENT, 4)).thenReturn(event("CANCELLED", 5));
        when(audit.ofEvent(EVENT))
                .thenReturn(
                        List.of(new AuditEntry(NOW, "zeynep", "event.cancel", "failure", "INV-BUS-0004", null, null)));
        navigate(EventView.class);
        test(find(TextField.class).withId("event-id").single()).setValue(EVENT.toString());
        test(find(Button.class).withId("find").single()).click();

        test(find(Button.class).withId("cancel").single()).click();

        verify(events).cancel(EVENT, 4);
        assertThat(find(Button.class).withId("publish").single().isEnabled()).isFalse();
        assertThat(find(Button.class).withId("cancel").single().isEnabled()).isFalse();
        var timeline = grid("timeline");
        assertThat(timeline.getCellText(0, 4)).isEqualTo("INV-BUS-0004");
        assertThat(timeline.getCellText(0, 5)).isEmpty();
    }

    @Test
    void anIdThatIsNotAUuidMarksTheFieldAndCallsNothing() {
        navigate(EventView.class);
        test(find(TextField.class).withId("event-id").single()).setValue("konser");

        test(find(Button.class).withId("find").single()).click();

        assertThat(find(TextField.class).withId("event-id").single().isInvalid())
                .isTrue();
        assertThat(find(Button.class).withId("publish").single().isEnabled()).isFalse();
        verify(events, times(0)).find(org.mockito.ArgumentMatchers.any());
    }

    /** Grid'in tipli test sürücüsü: sorgu ham tip döndürür, satırın tipini test bilir. */
    @SuppressWarnings("unchecked")
    private <T> GridTester<Grid<T>, T> grid(String id) {
        return test((Grid<T>) find(Grid.class).withId(id).single());
    }

    private static EventDetail event(String status, long version) {
        return new EventDetail(
                EVENT,
                UUID.fromString("0b9e0a3c-7a51-4a8b-9a77-1f2e3d4c5b6a"),
                "Konser",
                Instant.parse("2027-01-10T18:00:00Z"),
                Instant.parse("2027-01-10T21:00:00Z"),
                status,
                version);
    }
}
