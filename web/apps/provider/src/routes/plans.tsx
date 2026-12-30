import { describeFee } from "@reservation/i18n";
import { Badge, Button, Card, ProblemAlert, usePageTitle } from "@reservation/ui";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { useOwnPlans } from "../membership.ts";

/** Sağlayıcının kendi üyelik planları, yeniden eskiye; kapatılmışlar dahil. */
export function Plans() {
  const { t, i18n } = useTranslation();
  usePageTitle(t("app.provider"), t("manage.plans"));
  const plans = useOwnPlans();
  const items = plans.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-4">
      <div className="flex items-center justify-between gap-4">
        <h2 className="text-xl font-semibold">{t("manage.plans")}</h2>
        <Button asChild>
          <Link to="/plans/new">{t("manage.newPlan")}</Link>
        </Button>
      </div>
      {plans.isPending ? <p>{t("app.loading")}</p> : null}
      <ProblemAlert problem={plans.error} />
      {plans.isSuccess && items.length === 0 ? <p>{t("manage.noPlans")}</p> : null}
      {items.length > 0 ? (
        <Card className="p-0">
          <ul aria-label={t("manage.plans")} className="divide-y divide-border">
            {items.map((plan) => (
              <li key={plan.id} className="flex items-center justify-between gap-4 px-4 py-3">
                <div className="min-w-0">
                  <Link
                    to="/plans/$planId"
                    params={{ planId: plan.id }}
                    className="block truncate font-medium underline"
                  >
                    {plan.name}
                  </Link>
                  <span className="text-sm text-muted-foreground">{describeFee(plan.current, t, i18n.language)}</span>
                </div>
                <Badge>{plan.closedAt ? t("manage.closed") : t("manage.planOpen")}</Badge>
              </li>
            ))}
          </ul>
        </Card>
      ) : null}
      {plans.hasNextPage ? (
        <Button variant="outline" disabled={plans.isFetchingNextPage} onClick={() => void plans.fetchNextPage()}>
          {t("discover.more")}
        </Button>
      ) : null}
    </div>
  );
}
