import { AppShell } from "@reservation/ui";
import { createRootRoute, createRoute, createRouter, Outlet, type RouterHistory } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { AccountActions } from "./components/account-actions.tsx";
import { useMe } from "./me.ts";
import { Home } from "./routes/home.tsx";

function Layout() {
  const { t } = useTranslation();
  const me = useMe();
  return (
    <AppShell title={t("app.customer")} actions={me.data ? <AccountActions name={me.data.name} /> : null}>
      <Outlet />
    </AppShell>
  );
}

const rootRoute = createRootRoute({ component: Layout });
const indexRoute = createRoute({ getParentRoute: () => rootRoute, path: "/", component: Home });
const routeTree = rootRoute.addChildren([indexRoute]);

/** Tarayıcıda varsayılan geçmiş; testte `createMemoryHistory`. */
export function createAppRouter(history?: RouterHistory) {
  return createRouter({ routeTree, history, basepath: import.meta.env.BASE_URL });
}

declare module "@tanstack/react-router" {
  interface Register {
    router: ReturnType<typeof createAppRouter>;
  }
}
