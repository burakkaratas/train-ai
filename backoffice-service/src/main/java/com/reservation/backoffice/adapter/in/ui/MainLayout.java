package com.reservation.backoffice.adapter.in.ui;

import com.vaadin.flow.component.applayout.AppLayout;
import com.vaadin.flow.component.applayout.DrawerToggle;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.H1;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.orderedlayout.FlexComponent;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.sidenav.SideNav;
import com.vaadin.flow.component.sidenav.SideNavItem;
import com.vaadin.flow.spring.security.AuthenticationContext;
import jakarta.annotation.security.RolesAllowed;
import java.io.Serial;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/** Üst çubuk (kullanıcı, çıkış) ve yan menü; bütün görünümler bunun içinde. */
@RolesAllowed(com.reservation.platform.security.Roles.ADMIN)
public final class MainLayout extends AppLayout {

    @Serial
    private static final long serialVersionUID = 1L;

    public MainLayout(AuthenticationContext authentication) {
        String user = authentication
                .getAuthenticatedUser(OidcUser.class)
                .map(OidcUser::getPreferredUsername)
                .orElse("");
        var logout = new Button("Çıkış", _ -> authentication.logout());
        logout.setId("logout");
        var who = new Span(user);
        who.setId("current-user");
        var bar = new HorizontalLayout(new DrawerToggle(), new H1("Backoffice"), who, logout);
        bar.setWidthFull();
        bar.setDefaultVerticalComponentAlignment(FlexComponent.Alignment.CENTER);
        bar.expand(bar.getComponentAt(1));
        addToNavbar(bar);

        var nav = new SideNav();
        nav.addItem(new SideNavItem("Gelir", RevenueView.class));
        nav.addItem(new SideNavItem("Üyelikler", MembershipView.class));
        nav.addItem(new SideNavItem("Mutabakat", ReconciliationView.class));
        nav.addItem(new SideNavItem("Etkinlik", EventView.class));
        addToDrawer(nav);
    }
}
