import type { Problem } from "@reservation/api-client";
import { dayStart, formatMoney, formatTime, localDay } from "@reservation/i18n";
import { Button, Card, CardDescription, CardTitle, Input, ProblemAlert, usePageTitle } from "@reservation/ui";
import { getRouteApi, Link } from "@tanstack/react-router";
import { useId, useState } from "react";
import { useTranslation } from "react-i18next";
import { HoldSummary } from "../components/hold-summary.tsx";
import { PlansLink } from "../components/plans-link.tsx";
import { TimeRangeGrid } from "../components/time-range-grid.tsx";
import {
  type ActiveHold,
  isProblemWithStatus,
  type Resource,
  useHoldRange,
  useRelease,
  useResource,
  useSchedule,
} from "../inventory.ts";
import { holdPrice } from "../lib/hold-price.ts";
import { cellsOf, checkRange, type Occupied } from "../lib/range.ts";

const route = getRouteApi("/resources/$resourceId");

/** Kiralık kaynak: gün seçimi URL'de (`?day=`), günün adımları ızgarada, başlangıç ve bitiş tıklanır. */
export function ResourcePage() {
  const { t } = useTranslation();
  const { resourceId } = route.useParams();
  const { day } = route.useSearch();
  const navigate = route.useNavigate();
  const resource = useResource(resourceId);
  usePageTitle(t("app.customer"), resource.data?.name);
  const dayId = useId();
  const today = localDay(new Date());
  const selectedDay = day ?? today;

  if (resource.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (resource.isError || !resource.data || !resource.data.rental) {
    return <ProblemAlert problem={resource.error} />;
  }

  return (
    <div className="flex flex-col gap-6">
      <Link to="/" search={{}} className="text-sm underline">
        {t("range.back")}
      </Link>
      <Card>
        <CardTitle>{resource.data.name}</CardTitle>
        <CardDescription>
          {t("discover.increment", {
            minutes: resource.data.rental.incrementMinutes,
            min: resource.data.rental.minMinutes,
            max: resource.data.rental.maxMinutes,
          })}
        </CardDescription>
        <PlansLink provider={resource.data.ownerId} />
      </Card>
      <div className="flex items-end gap-3">
        <div className="flex flex-col gap-1">
          <label htmlFor={dayId} className="text-sm font-medium">
            {t("range.day")}
          </label>
          <Input
            id={dayId}
            type="date"
            min={today}
            value={selectedDay}
            onChange={(event) =>
              navigate({ search: event.target.value ? { day: event.target.value } : {}, replace: true })
            }
          />
        </div>
      </div>
      <RangeSection key={selectedDay} resource={resource.data} rental={resource.data.rental} day={selectedDay} />
    </div>
  );
}

type Rental = NonNullable<Resource["rental"]>;

function RangeSection({ resource, rental, day }: { resource: Resource; rental: Rental; day: string }) {
  const { t, i18n } = useTranslation();
  const from = dayStart(day);
  const to = new Date(from.getTime() + 24 * 60 * 60_000);
  const schedule = useSchedule(resource.id, from, to);
  const hold = useHoldRange(resource.id);
  const [selection, setSelection] = useState<{ start: number; end: number } | null>(null);
  const [active, setActive] = useState<ActiveHold | null>(null);
  const [problem, setProblem] = useState<Problem | null>(null);
  const release = useRelease(async () => {
    setActive(null);
    await schedule.refetch();
  });

  if (schedule.isPending) {
    return <p>{t("app.loading")}</p>;
  }
  if (schedule.isError || !schedule.data) {
    return <ProblemAlert problem={schedule.error} />;
  }
  const cells = cellsOf(day, rental.incrementMinutes);
  const occupied: Occupied[] = schedule.data.entries.map((entry) => ({
    from: new Date(entry.startsAt),
    until: new Date(entry.occupiedUntil ?? entry.endsAt),
  }));
  const check = selection
    ? checkRange(cells, selection.start, selection.end, occupied, rental.minMinutes, rental.maxMinutes)
    : null;
  const hourly = rental.hourlyPrice;
  const priceFor = (minutes: number) => ({ amount: (hourly.amount * minutes) / 60, currency: hourly.currency });

  const pick = (index: number) => {
    setProblem(null);
    setSelection((previous) => {
      if (!previous || previous.start !== previous.end) {
        return { start: index, end: index };
      }
      return index >= previous.start ? { start: previous.start, end: index } : { start: index, end: previous.start };
    });
  };

  const submit = () => {
    if (!check?.ok) {
      return;
    }
    const minutes = check.minutes;
    hold.mutate(
      { from: check.from, to: check.to },
      {
        onSuccess: (result) => {
          setSelection(null);
          setActive({
            location: { kind: "range", resourceId: resource.id, holdId: result.id },
            expiresAt: result.expiresAt,
            ...holdPrice(priceFor(minutes), result.price),
            description: t("hold.range", {
              start: formatTime(new Date(result.from), i18n.language),
              end: formatTime(new Date(result.to), i18n.language),
            }),
          });
        },
        onError: (error) => {
          if (isProblemWithStatus(error, 409)) {
            setSelection(null);
            setProblem({ ...error, detail: t("range.takenRefresh", { detail: error.detail ?? "" }) });
          } else {
            setProblem(error as Problem);
          }
        },
      },
    );
  };

  let status: string;
  if (!selection) {
    status = t("range.none");
  } else if (selection.start === selection.end && check && !check.ok && check.reason === "tooShort") {
    status = t("range.selectedStart", { start: formatTime(cells[selection.start]?.start ?? from, i18n.language) });
  } else if (check?.ok) {
    const price = priceFor(check.minutes);
    status = t("range.selected", {
      start: formatTime(check.from, i18n.language),
      end: formatTime(check.to, i18n.language),
      minutes: check.minutes,
      price: formatMoney(price.amount, price.currency, i18n.language),
    });
  } else {
    status = t(`range.${check?.reason ?? "blocked"}`, { min: rental.minMinutes, max: rental.maxMinutes });
  }

  return (
    <Card className="flex flex-col gap-4">
      <CardDescription className="mt-0">
        {t("discover.hourly", { price: formatMoney(hourly.amount, hourly.currency, i18n.language) })}
      </CardDescription>
      <TimeRangeGrid day={day} cells={cells} occupied={occupied} now={new Date()} selection={selection} onPick={pick} />
      <p aria-live="polite" className="text-sm" data-testid="range-status">
        {status}
      </p>
      <ProblemAlert problem={problem} />
      <div>
        <Button type="button" onClick={submit} disabled={!check?.ok || hold.isPending}>
          {hold.isPending ? t("range.holding") : t("range.hold")}
        </Button>
      </div>
      {active ? (
        <HoldSummary hold={active} onRelease={() => release.mutate(active.location)} releasing={release.isPending} />
      ) : null}
      <ProblemAlert problem={release.error} />
    </Card>
  );
}
