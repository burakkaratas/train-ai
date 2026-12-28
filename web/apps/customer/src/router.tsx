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
import { BookingPage } from "./routes/booking.tsx";
import { BookingsPage } from "./routes/bookings.tsx";
import { Discover } from "./routes/discover.tsx";
import { EventPage } from "./routes/event.tsx";
import { ResourcePage } from "./routes/resource.tsx";
import { validateDiscoverSearch, validateEventSearch, validateResourceSearch } from "./search.ts";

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
const routeTree = rootRoute.addChildren([indexRoute, eventRoute, resourceRoute, bookingsRoute, bookingRoute]);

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
