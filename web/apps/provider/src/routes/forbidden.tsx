import { Button, Card, CardDescription, CardTitle, usePageTitle } from "@reservation/ui";
import { useTranslation } from "react-i18next";

/**
 * 403 ekranı (ADR-0096): giriş yapmış ama sağlayıcı olmayan kullanıcı. Gerçek koruma API'de (servisler rolü denetler,
 * ADR-0014); bu ekran yalnızca yolu gösterir. Sayfa kabuğunu web-bff her girişli kullanıcıya verir ki ekran uygulamanın
 * dilinde olsun.
 */
export function Forbidden({ roles }: { roles: readonly string[] }) {
  const { t } = useTranslation();
  usePageTitle(t("app.provider"), t("forbidden.title"));
  return (
    <Card role="alert">
      <CardTitle>{t("forbidden.title")}</CardTitle>
      <CardDescription>{t("forbidden.detail", { roles: roles.join(", ") })}</CardDescription>
      <Button asChild variant="secondary" className="mt-4">
        <a href="/">{t("forbidden.toCustomer")}</a>
      </Button>
    </Card>
  );
}
