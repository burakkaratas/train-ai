import { describeFee, describePerks } from "@reservation/i18n";
import { Button, Card, CardDescription, CardTitle, ProblemAlert, usePageTitle } from "@reservation/ui";
import { getRouteApi, Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { PerkList } from "../components/perk-list.tsx";
import { type Plan, usePlans } from "../memberships.ts";

const route = getRouteApi("/plans");

/** Üyelik planları; `?provider=` ile (etkinlik ve kaynak sayfasından) tek sağlayıcınınkiler. */
export function PlansPage() {
  const { t } = useTranslation();
  usePageTitle(t("app.customer"), t("plan.title"));
  const { provider } = route.useSearch();
  const plans = usePlans(provider);
  const items = plans.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <div className="flex flex-col gap-4">
      <h2 className="text-lg font-semibold">{t("plan.title")}</h2>
      <p className="text-sm">{provider ? t("plan.ofProvider") : t("plan.intro")}</p>
      {provider ? (
        <Link to="/plans" search={{}} className="self-start text-sm underline">
          {t("plan.all")}
        </Link>
      ) : null}
      {plans.isPending ? <p>{t("app.loading")}</p> : null}
      <ProblemAlert problem={plans.error} />
      {plans.isSuccess && items.length === 0 ? <p>{t("plan.none")}</p> : null}
      <ul className="grid gap-3 sm:grid-cols-2">
        {items.map((plan) => (
          <PlanCard key={plan.id} plan={plan} />
        ))}
      </ul>
      {plans.hasNextPage ? (
        <div>
          <Button
            type="button"
            variant="outline"
            disabled={plans.isFetchingNextPage}
            onClick={() => plans.fetchNextPage()}
          >
            {t("discover.more")}
          </Button>
        </div>
      ) : null}
    </div>
  );
}

function PlanCard({ plan }: { plan: Plan }) {
  const { t, i18n } = useTranslation();
  return (
    <li>
      <Card data-testid="plan-card" data-plan-id={plan.id} className="flex h-full flex-col gap-2">
        <CardTitle>
          <Link to="/plans/$planId" params={{ planId: plan.id }} className="underline underline-offset-4">
            {plan.name}
          </Link>
        </CardTitle>
        <CardDescription className="mt-0">{describeFee(plan.current, t, i18n.language)}</CardDescription>
        <PerkList perks={describePerks(plan.current, t)} />
      </Card>
    </li>
  );
}
