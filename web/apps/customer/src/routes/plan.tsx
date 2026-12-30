import { describeFee, describePerks, formatMoney } from "@reservation/i18n";
import { Alert, Button, Card, CardDescription, CardTitle, ProblemAlert, usePageTitle } from "@reservation/ui";
import { getRouteApi, Link } from "@tanstack/react-router";
import { useState } from "react";
import { useTranslation } from "react-i18next";
import type { PaymentMethod } from "../bookings.ts";
import { PaymentMethods } from "../components/payment-methods.tsx";
import { PerkList } from "../components/perk-list.tsx";
import { RequestState } from "../components/request-state.tsx";
import { type Plan, usePlan, useSubscribe } from "../memberships.ts";

const route = getRouteApi("/plans/$planId");

/** Plan ve üye olma. Ücret kabul edilince üyeliğin sayfasına gidilir, sonuç orada beklenir (ADR-0104). */
export function PlanPage() {
  const { t, i18n } = useTranslation();
  const { planId } = route.useParams();
  const plan = usePlan(planId);
  usePageTitle(t("app.customer"), plan.data?.name);
  if (plan.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (!plan.data) {
    return <ProblemAlert problem={plan.error} />;
  }
  return (
    <div className="flex flex-col gap-6">
      <Link to="/plans" search={{ provider: plan.data.providerId }} className="text-sm underline">
        {t("plan.back")}
      </Link>
      <Card data-testid="plan-detail" data-version={plan.data.current.number}>
        <CardTitle>{plan.data.name}</CardTitle>
        <CardDescription>{describeFee(plan.data.current, t, i18n.language)}</CardDescription>
        <div className="mt-3">
          <PerkList perks={describePerks(plan.data.current, t)} />
        </div>
        {plan.data.closedAt ? (
          <Alert tone="info" className="mt-4">
            {t("plan.closed")}
          </Alert>
        ) : (
          <Subscribe plan={plan.data} />
        )}
      </Card>
    </div>
  );
}

function Subscribe({ plan }: { plan: Plan }) {
  const { t, i18n } = useTranslation();
  const navigate = route.useNavigate();
  const [method, setMethod] = useState<PaymentMethod>("card");
  const subscription = useSubscribe(plan);
  const price = formatMoney(plan.current.amount, plan.current.currency, i18n.language);
  return (
    <form
      className="mt-4 flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        subscription.subscribe(
          method,
          (membership) => void navigate({ to: "/memberships/$membershipId", params: { membershipId: membership.id } }),
        );
      }}
    >
      <p className="text-sm">{t("plan.renews", { months: plan.current.periodMonths })}</p>
      <PaymentMethods value={method} onChange={setMethod} disabled={subscription.isPending} />
      <div>
        <Button type="submit" disabled={subscription.isPending}>
          {subscription.isPending ? t("booking.paying") : t("plan.subscribe", { price })}
        </Button>
      </div>
      <RequestState request={subscription} />
    </form>
  );
}
