import { Card, CardDescription, CardTitle } from "@reservation/ui";
import { useTranslation } from "react-i18next";
import { useMe } from "../me.ts";

export function Home() {
  const { t } = useTranslation();
  const me = useMe();
  if (!me.data) {
    return <p>{t("app.loading")}</p>;
  }
  return (
    <Card>
      <CardTitle>{t("home.greeting", { name: me.data.name })}</CardTitle>
      <CardDescription>{t("home.roles", { roles: me.data.roles.join(", ") })}</CardDescription>
      <CardDescription>{t("home.customerIntro")}</CardDescription>
    </Card>
  );
}
