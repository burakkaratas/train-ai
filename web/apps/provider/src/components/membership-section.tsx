import { formatCount, formatMoney, formatPercent } from "@reservation/i18n";
import { Card, CardDescription, CardTitle, cn, ProblemAlert } from "@reservation/ui";
import { useTranslation } from "react-i18next";
import type { DayRange } from "../lib/period.ts";
import { useOwnPlans } from "../membership.ts";
import { type MembershipRevenue, useMembershipReport, useMembershipRevenue } from "../reporting.ts";
import { AsOf } from "./as-of.tsx";
import { BarTable } from "./bar-table.tsx";

/** Para birimi başına dönemin plan geliri. */
export function planRevenue(days: MembershipRevenue["days"]) {
  const totals = new Map<string, { currency: string; amount: number; payments: number }>();
  for (const { currency, amount, payments } of days) {
    const total = totals.get(currency) ?? { currency, amount: 0, payments: 0 };
    totals.set(currency, { currency, amount: total.amount + amount, payments: total.payments + payments });
  }
  return [...totals.values()].sort((a, b) => a.currency.localeCompare(b.currency));
}

/** Üyelikler (ADR-0107): üye sayıları, ayrılma ve plan geliri; plan geliri rezervasyonun net gelirine karışmaz. */
export function MembershipSection({ range, shown }: { range: DayRange; shown: boolean }) {
  const { t, i18n } = useTranslation();
  const report = useMembershipReport(range);
  const revenue = useMembershipRevenue(range);
  const plans = useOwnPlans({ limit: 100 });
  if (!shown) {
    return null;
  }
  if (report.isPending || revenue.isPending || plans.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (report.isError || revenue.isError) {
    return <ProblemAlert problem={report.error ?? revenue.error} />;
  }
  const count = (value: number) => formatCount(value, i18n.language);
  const { total } = report.data;
  // Planların adı raporda yok; sahibinden okunur, okunamazsa numarasıyla gösterilir.
  const names = new Map(plans.data?.pages.flatMap((page) => page.items).map((plan) => [plan.id, plan.name]));
  const largest = Math.max(1, ...report.data.plans.map((plan) => plan.members.current));
  const figures = [
    { key: "current", label: t("report.members"), value: count(total.current) },
    { key: "pastDue", label: t("report.membersPastDue"), value: count(total.pastDue) },
    { key: "joined", label: t("report.membersJoined"), value: count(total.joined) },
    { key: "left", label: t("report.membersLeft"), value: count(total.left) },
    {
      key: "churn",
      label: t("report.churn"),
      value: typeof total.churn === "number" ? formatPercent(total.churn, i18n.language) : t("report.noChurn"),
    },
  ];
  return (
    <Card
      data-testid="memberships"
      className={cn("flex flex-col gap-6", (report.isPlaceholderData || revenue.isPlaceholderData) && "opacity-60")}
    >
      <div>
        <CardTitle>{t("report.memberships")}</CardTitle>
        <CardDescription>
          {report.data.plans.length === 0 ? t("report.noMemberships") : t("report.membershipsHint")}
        </CardDescription>
      </div>
      {report.data.plans.length === 0 ? null : (
        <>
          <dl className="flex flex-wrap gap-x-8 gap-y-3">
            {figures.map((figure) => (
              <div key={figure.key} data-testid={`members-${figure.key}`}>
                <dt className="text-sm text-muted-foreground">{figure.label}</dt>
                <dd className="text-lg font-semibold tabular-nums">{figure.value}</dd>
              </div>
            ))}
          </dl>
          <BarTable
            caption={t("report.memberships")}
            columns={[t("report.plan"), t("report.members"), t("report.planChange")]}
            rows={report.data.plans.map(({ planId, members }) => ({
              key: planId,
              label: names.get(planId) ?? planId,
              ratio: members.current / largest,
              value: count(members.current),
              detail: `+${count(members.joined)} / −${count(members.left)}`,
            }))}
          />
          <AsOf value={report.data.asOf} />
        </>
      )}
      {planRevenue(revenue.data.days).map(({ currency, amount, payments }) => (
        <div key={currency} data-testid={`plan-revenue-${currency}`}>
          <h3 className="text-sm font-medium">{t("report.planRevenue", { currency })}</h3>
          <p className="text-2xl font-semibold">{formatMoney(amount, currency, i18n.language)}</p>
          <p className="text-sm text-muted-foreground">{t("report.planRevenueCount", { payments: count(payments) })}</p>
          <AsOf value={revenue.data.asOf} />
        </div>
      ))}
    </Card>
  );
}
