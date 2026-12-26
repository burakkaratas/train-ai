import { createI18n, resolveLocale } from "@reservation/i18n";
import { QueryClientProvider } from "@tanstack/react-query";
import { type RouterHistory, RouterProvider } from "@tanstack/react-router";
import { useMemo } from "react";
import { I18nextProvider } from "react-i18next";
import { queryClient } from "./api.ts";
import { useMe } from "./me.ts";
import { createAppRouter } from "./router.tsx";

/**
 * Önce kimlik (ADR-0095): dil kullanıcının Keycloak `locale`'inden, yoksa tarayıcıdan. 401 gelirse api-client sayfayı
 * yeniden yükler ve web-bff girişe yönlendirir; bu bileşen o sırada yükleniyor görünür.
 */
function Boot({ history }: { history?: RouterHistory }) {
  const me = useMe();
  const locale = resolveLocale([me.data?.locale, ...navigator.languages]);
  const i18n = useMemo(() => createI18n(locale), [locale]);
  const router = useMemo(() => createAppRouter(history), [history]);
  if (me.isPending) {
    return <p lang={locale}>…</p>;
  }
  if (me.isError) {
    return (
      <p role="alert" lang={locale}>
        {i18n.t("error.title")}
      </p>
    );
  }
  return (
    <I18nextProvider i18n={i18n}>
      <RouterProvider router={router} />
    </I18nextProvider>
  );
}

export function App({ history }: { history?: RouterHistory }) {
  return (
    <QueryClientProvider client={queryClient}>
      <Boot history={history} />
    </QueryClientProvider>
  );
}
