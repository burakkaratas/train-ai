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
import { validateReportSearch } from "./lib/period.ts";
import { isProvider, useMe } from "./me.ts";
import { EventPage } from "./routes/event.tsx";
import { NewEvent } from "./routes/event-new.tsx";
import { Events } from "./routes/events.tsx";
import { Forbidden } from "./routes/forbidden.tsx";
import { PlanPage } from "./routes/plan.tsx";
import { NewPlan } from "./routes/plan-new.tsx";
import { Plans } from "./routes/plans.tsx";
import { Reports } from "./routes/reports.tsx";
import { ResourcePage } from "./routes/resource.tsx";
import { NewResource } from "./routes/resource-new.tsx";
import { Resources } from "./routes/resources.tsx";

/** Rol kapısı düzende: sağlayıcı olmayan hiçbir sayfayı açmaz, sayfaların istekleri de gitmez. Asıl koruma API'de. */
function Layout() {
  const { t } = useTranslation();
  const me = useMe();
  const path = useLocation({ select: (location) => location.pathname });
  return (
    <AppShell title={t("app.provider")} path={path} actions={me.data ? <AccountActions name={me.data.name} /> : null}>
      {me.data && !isProvider(me.data.roles) ? (
        <Forbidden roles={me.data.roles} />
      ) : (
        <>
          <Menu />
          <Outlet />
        </>
      )}
    </AppShell>
  );
}

function Menu() {
  const { t } = useTranslation();
  const style = { className: "border-b-2 border-transparent pb-1", activeProps: { className: "!border-foreground" } };
  return (
    <nav aria-label={t("manage.menu")} className="mb-6 flex flex-wrap gap-x-6 gap-y-2 text-sm font-medium">
      <Link to="/" activeOptions={{ exact: true, includeSearch: false }} {...style}>
        {t("report.title")}
      </Link>
      <Link to="/events" {...style}>
        {t("manage.events")}
      </Link>
      <Link to="/resources" {...style}>
        {t("manage.resources")}
      </Link>
      <Link to="/plans" {...style}>
        {t("manage.plans")}
      </Link>
    </nav>
  );
}

const rootRoute = createRootRoute({ component: Layout });
const routeTree = rootRoute.addChildren([
  createRoute({
    getParentRoute: () => rootRoute,
    path: "/",
    validateSearch: validateReportSearch,
    component: Reports,
  }),
  createRoute({ getParentRoute: () => rootRoute, path: "/events", component: Events }),
  createRoute({ getParentRoute: () => rootRoute, path: "/events/new", component: NewEvent }),
  createRoute({ getParentRoute: () => rootRoute, path: "/events/$eventId", component: EventPage }),
  createRoute({ getParentRoute: () => rootRoute, path: "/resources", component: Resources }),
  createRoute({ getParentRoute: () => rootRoute, path: "/resources/new", component: NewResource }),
  createRoute({ getParentRoute: () => rootRoute, path: "/resources/$resourceId", component: ResourcePage }),
  createRoute({ getParentRoute: () => rootRoute, path: "/plans", component: Plans }),
  createRoute({ getParentRoute: () => rootRoute, path: "/plans/new", component: NewPlan }),
  createRoute({ getParentRoute: () => rootRoute, path: "/plans/$planId", component: PlanPage }),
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
