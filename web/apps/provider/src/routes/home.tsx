import { Card, CardDescription, CardTitle } from "@reservation/ui";
import { useTranslation } from "react-i18next";
import { useMe } from "../me.ts";
import { Forbidden } from "./forbidden.tsx";

/** Sağlayıcı ya da yönetici (hiyerarşi `/api/me`'de açılmış: ADMIN her ikisini taşır). */
export function isProvider(roles: readonly string[]): boolean {
  return roles.includes("PROVIDER");
}

export function Home() {
  const { t } = useTranslation();
  const me = useMe();
  if (!me.data) {
    return <p>{t("app.loading")}</p>;
  }
  if (!isProvider(me.data.roles)) {
    return <Forbidden roles={me.data.roles} />;
  }
  return (
    <Card>
      <CardTitle>{t("home.greeting", { name: me.data.name })}</CardTitle>
      <CardDescription>{t("home.roles", { roles: me.data.roles.join(", ") })}</CardDescription>
      <CardDescription>{t("home.providerIntro")}</CardDescription>
    </Card>
  );
}
