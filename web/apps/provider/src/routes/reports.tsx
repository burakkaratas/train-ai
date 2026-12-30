import { formatCount, formatPercent } from "@reservation/i18n";
import { Button, Card, CardDescription, CardTitle, cn, ProblemAlert, usePageTitle } from "@reservation/ui";
import { getRouteApi, Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { AsOf } from "../components/as-of.tsx";
import { BarTable } from "../components/bar-table.tsx";
import { EventOccupancyTable } from "../components/event-occupancy.tsx";
import { MembershipSection } from "../components/membership-section.tsx";
import { RevenueChart, revenueSeries } from "../components/revenue-chart.tsx";
import { useOwnEvents, useOwnResources } from "../inventory.ts";
import { type DayRange, DEFAULT_PERIOD, daysOf, lastDays, PERIODS } from "../lib/period.ts";
import { useMe } from "../me.ts";
import { useOwnPlans } from "../membership.ts";
import {
  type FunnelStatus,
  useEventOccupancies,
  useFunnel,
  useMembershipReport,
  useMembershipRevenue,
  useResourceOccupancies,
  useRevenue,
} from "../reporting.ts";

const route = getRouteApi("/");

/** Doluluk bölümünde en çok kaç etkinlik ve kaynak: her biri ayrı bir istek. Ötekilerinki kendi sayfasında. */
const OCCUPANCY_LIMIT = 5;

/**
 * Raporlar (ADR-0078, ADR-0098): dönem URL'de (`?days=`), bütün bölümler aynı döneme bakar. İstekler birlikte gider ama
 * bölümler yukarıdan aşağı sırayla görünür (ADR-0100): alttaki önce çizilseydi, üsttekinin yanıtı onu aşağı iterdi (CLS).
 */
export function Reports() {
  const { t } = useTranslation();
  usePageTitle(t("app.provider"), t("report.title"));
  const me = useMe();
  const { days = DEFAULT_PERIOD } = route.useSearch();
  const range = lastDays(days, new Date());
  const revenueShown = !useRevenue(range).isPending;
  const funnelShown = !useFunnel(range).isPending && revenueShown;
  const memberships = [useMembershipReport(range), useMembershipRevenue(range), useOwnPlans({ limit: 100 })];
  const membershipsShown = funnelShown && memberships.every((query) => !query.isPending);
  return (
    <div className="flex flex-col gap-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-sm text-muted-foreground">{t("home.greeting", { name: me.data?.name })}</p>
          <h2 className="text-xl font-semibold">{t("report.title")}</h2>
        </div>
        <nav aria-label={t("report.period")} className="flex gap-1">
          {PERIODS.map((period) => (
            <Button key={period} asChild size="sm" variant={period === days ? "default" : "outline"}>
              <Link to="/" search={period === DEFAULT_PERIOD ? {} : { days: period }} activeOptions={{ exact: true }}>
                {t("report.lastDays", { count: period })}
              </Link>
            </Button>
          ))}
        </nav>
      </div>
      <RevenueSection range={range} />
      <FunnelSection range={range} shown={revenueShown} />
      <MembershipSection range={range} shown={funnelShown} />
      <OccupancySection range={range} shown={membershipsShown} />
    </div>
  );
}

function RevenueSection({ range }: { range: DayRange }) {
  const { t } = useTranslation();
  const revenue = useRevenue(range);
  if (revenue.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (revenue.isError) {
    return <ProblemAlert problem={revenue.error} />;
  }
  const currencies = [...new Set(revenue.data.days.map((day) => day.currency))].sort((a, b) => a.localeCompare(b));
  return (
    <section
      aria-label={t("report.revenueSection")}
      className={cn("flex flex-col gap-2", revenue.isPlaceholderData && "opacity-60")}
    >
      {currencies.length === 0 ? (
        <Card>
          <CardTitle>{t("report.revenueSection")}</CardTitle>
          <CardDescription>{t("report.noRevenue")}</CardDescription>
        </Card>
      ) : (
        currencies.map((currency) => (
          <RevenueChart
            key={currency}
            currency={currency}
            points={revenueSeries(revenue.data.days, daysOf(range), currency)}
          />
        ))
      )}
      <AsOf value={revenue.data.asOf} />
    </section>
  );
}

const FUNNEL_ORDER = [
  "PENDING_PAYMENT",
  "PAYING",
  "CONFIRMED",
  "FAILED",
  "EXPIRED",
  "CANCELLED",
] as const satisfies readonly FunnelStatus[];

function FunnelSection({ range, shown }: { range: DayRange; shown: boolean }) {
  const { t, i18n } = useTranslation();
  const funnel = useFunnel(range);
  if (!shown) {
    return null;
  }
  if (funnel.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (funnel.isError) {
    return <ProblemAlert problem={funnel.error} />;
  }
  const label = {
    PENDING_PAYMENT: t("report.funnelOpened"),
    PAYING: t("report.funnelPaying"),
    CONFIRMED: t("report.funnelConfirmed"),
    FAILED: t("report.funnelFailed"),
    EXPIRED: t("report.funnelExpired"),
    CANCELLED: t("report.funnelCancelled"),
  } as const;
  const counts = new Map(funnel.data.steps.map((step) => [step.status, step.bookings]));
  const count = (status: FunnelStatus) => counts.get(status) ?? 0;
  const opened = count("PENDING_PAYMENT");
  const largest = Math.max(1, ...FUNNEL_ORDER.map(count));
  return (
    <Card data-testid="funnel" className={cn(funnel.isPlaceholderData && "opacity-60")}>
      <CardTitle>{t("report.funnel")}</CardTitle>
      <CardDescription data-testid="conversion">
        {opened > 0
          ? t("report.conversion", { ratio: formatPercent(count("CONFIRMED") / opened, i18n.language) })
          : t("report.noBookings")}
      </CardDescription>
      <div className="mt-4 flex flex-col gap-2">
        <BarTable
          caption={t("report.funnel")}
          columns={[t("report.step"), t("report.bookings")]}
          rows={FUNNEL_ORDER.map((status) => ({
            key: status,
            label: label[status],
            ratio: count(status) / largest,
            value: formatCount(count(status), i18n.language),
          }))}
        />
        <AsOf value={funnel.data.asOf} />
      </div>
    </Card>
  );
}

function OccupancySection({ range, shown }: { range: DayRange; shown: boolean }) {
  const { t, i18n } = useTranslation();
  const events = useOwnEvents();
  const rentals = useOwnResources({ rentable: true });
  const published = (events.data?.pages.flatMap((page) => page.items) ?? [])
    .filter((event) => event.status === "PUBLISHED")
    .slice(0, OCCUPANCY_LIMIT);
  const rentable = (rentals.data?.pages.flatMap((page) => page.items) ?? []).slice(0, OCCUPANCY_LIMIT);
  const eventReports = useEventOccupancies(published.map((event) => event.id));
  const resourceReports = useResourceOccupancies(
    rentable.map((resource) => resource.id),
    range,
  );
  if (!shown) {
    return null;
  }
  if (events.isPending || rentals.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (events.isError || rentals.isError) {
    return <ProblemAlert problem={events.error ?? rentals.error} />;
  }
  // Kartın içi de sırayla: ilk bekleyen etkinliğe kadar. Kiralık kaynaklar en altta, hepsi birlikte.
  const waiting = eventReports.findIndex((report) => report.isPending);
  const ready = waiting === -1 ? published : published.slice(0, waiting);
  const rentalsReady = waiting === -1 && resourceReports.every((report) => !report.isPending);
  const rentalRows = rentable.flatMap((resource, index) => {
    const report = resourceReports[index]?.data;
    return report
      ? [
          {
            key: resource.id,
            label: resource.name,
            ratio: report.ratio,
            value: formatPercent(report.ratio, i18n.language),
            detail: t("report.hours", { hours: formatCount(report.bookedMinutes / 60, i18n.language) }),
          },
        ]
      : [];
  });
  return (
    <Card data-testid="occupancy" className="flex flex-col gap-6">
      <div>
        <CardTitle>{t("report.occupancy")}</CardTitle>
        <CardDescription>{t("report.occupancyHint", { count: OCCUPANCY_LIMIT })}</CardDescription>
      </div>
      {published.length === 0 && rentable.length === 0 ? <p className="text-sm">{t("report.noOccupancy")}</p> : null}
      {ready.map((event, index) => {
        const report = eventReports[index];
        return (
          <div key={event.id} data-testid="event-occupancy">
            <h3 className="mb-1 text-sm font-medium">
              <Link to="/events/$eventId" params={{ eventId: event.id }} className="underline">
                {event.name}
              </Link>
            </h3>
            {report?.data ? <EventOccupancyTable name={event.name} occupancy={report.data} /> : null}
            {/* Yeni yayınlanan etkinlik görünüm yenilenene dek raporda yok (RPT-BUS-0002, 404): hata değil, bekleme. */}
            {report?.isError ? <p className="text-sm text-muted-foreground">{t("report.notYet")}</p> : null}
          </div>
        );
      })}
      {rentalsReady && rentalRows.length > 0 ? (
        <div data-testid="rental-occupancy">
          <h3 className="mb-1 text-sm font-medium">{t("report.rentals")}</h3>
          <BarTable
            caption={t("report.rentals")}
            columns={[t("report.resource"), t("report.ratio"), t("report.booked")]}
            rows={rentalRows}
          />
          <AsOf value={resourceReports.find((report) => report.data)?.data?.asOf} />
        </div>
      ) : null}
    </Card>
  );
}
