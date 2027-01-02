import { AppShell } from "@reservation/ui";
import {
  createRootRoute,
  createRoute,
  createRouter,
  Link,
  Outlet,
  type RouterHistory,
  useLocation,
} from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { AccountActions } from "./components/account-actions.tsx";
import { useMe } from "./me.ts";
import { AccountPage } from "./routes/account.tsx";
import { BookingPage } from "./routes/booking.tsx";
import { BookingsPage } from "./routes/bookings.tsx";
import { Discover } from "./routes/discover.tsx";
import { EventPage } from "./routes/event.tsx";
import { MembershipPage } from "./routes/membership.tsx";
import { MembershipsPage } from "./routes/memberships.tsx";
import { PlanPage } from "./routes/plan.tsx";
import { PlansPage } from "./routes/plans.tsx";
import { ResourcePage } from "./routes/resource.tsx";
import { validateDiscoverSearch, validateEventSearch, validatePlansSearch, validateResourceSearch } from "./search.ts";

function Layout() {
  const { t } = useTranslation();
  const me = useMe();
  const path = useLocation({ select: (location) => location.pathname });
  return (
    <AppShell
      title={t("app.customer")}
      path={path}
      actions={
        <>
          <Link to="/" search={{}} activeOptions={{ exact: true }} className="underline">
            {t("booking.discover")}
          </Link>
          <Link to="/bookings" activeOptions={{ exact: true }} className="underline">
            {t("booking.mine")}
          </Link>
          <Link to="/memberships" activeOptions={{ exact: true }} className="underline">
            {t("membership.mine")}
          </Link>
          <Link to="/account" activeOptions={{ exact: true }} className="underline">
            {t("account.title")}
          </Link>
          {me.data ? <AccountActions name={me.data.name} /> : null}
        </>
      }
    >
      <Outlet />
    </AppShell>
  );
}

const rootRoute = createRootRoute({ component: Layout });
const indexRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/",
  validateSearch: validateDiscoverSearch,
  component: Discover,
});
const eventRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/events/$eventId",
  validateSearch: validateEventSearch,
  component: EventPage,
});
const resourceRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/resources/$resourceId",
  validateSearch: validateResourceSearch,
  component: ResourcePage,
});
const bookingsRoute = createRoute({ getParentRoute: () => rootRoute, path: "/bookings", component: BookingsPage });
const bookingRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/bookings/$bookingId",
  component: BookingPage,
});
// Üyelik sayfaları ilk yükte inmez (JS bütçesi, ADR-0100): çoğu ziyaret keşif ve rezervasyon.
const plansRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/plans",
  validateSearch: validatePlansSearch,
  component: PlansPage,
});
const planRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/plans/$planId",
  component: PlanPage,
});
const membershipsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/memberships",
  component: MembershipsPage,
});
const membershipRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: "/memberships/$membershipId",
  component: MembershipPage,
});
const accountRoute = createRoute({ getParentRoute: () => rootRoute, path: "/account", component: AccountPage });
const routeTree = rootRoute.addChildren([
  indexRoute,
  eventRoute,
  resourceRoute,
  bookingsRoute,
  bookingRoute,
  plansRoute,
  planRoute,
  membershipsRoute,
  membershipRoute,
  accountRoute,
]);

/** Tarayıcıda varsayılan geçmiş; testte `createMemoryHistory`. */
export function createAppRouter(history?: RouterHistory) {
  return createRouter({ routeTree, history, basepath: import.meta.env.BASE_URL });
}

export type AppRouter = ReturnType<typeof createAppRouter>;

declare module "@tanstack/react-router" {
  interface Register {
    router: AppRouter;
  }
}
