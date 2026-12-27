import { formatCount, formatMoney, formatUtcDay } from "@reservation/i18n";
import { Button, Card, CardTitle, cn } from "@reservation/ui";
import { type KeyboardEvent, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { niceTicks } from "../lib/scale.ts";
import type { RevenueDay } from "../reporting.ts";

export type RevenuePoint = Pick<RevenueDay, "day" | "net" | "captured" | "refunded">;

/** Raporun günleri dönemin bütün günlerine yayılır; ödemesiz gün sıfır. */
export function revenueSeries(rows: readonly RevenueDay[], days: readonly string[], currency: string): RevenuePoint[] {
  const byDay = new Map(rows.filter((row) => row.currency === currency).map((row) => [row.day, row]));
  return days.map((day) => byDay.get(day) ?? { day, net: 0, captured: 0, refunded: 0 });
}

/** İpucu grafiğin kenarından taşmasın: baştaki günlerde sağa, sondakilerde sola açılır. */
function tooltipShift(index: number, count: number): string {
  if (index < count / 3) {
    return "translateX(0)";
  }
  return index > (count * 2) / 3 ? "translateX(-100%)" : "translateX(-50%)";
}

function moveTo(key: string, index: number, count: number): number | undefined {
  switch (key) {
    case "ArrowLeft":
      return Math.max(0, index - 1);
    case "ArrowRight":
      return Math.min(count - 1, index + 1);
    case "Home":
      return 0;
    case "End":
      return count - 1;
    default:
      return undefined;
  }
}

/**
 * Bir para biriminin günlük net geliri (ADR-0098). Para birimi başına ayrı grafik: iki ölçek tek eksene konmaz. Her gün
 * bir `button`: fareyle, odakla ve dokunmayla aynı ipucu; tek sekme durağı, ok tuşlarıyla gezilir. İade alınandan
 * büyükse çubuk sıfırın altına iner. Aynı sayılar tablo görünümünde.
 */
export function RevenueChart({ currency, points }: { currency: string; points: RevenuePoint[] }) {
  const { t, i18n } = useTranslation();
  const [asTable, setAsTable] = useState(false);
  const total = points.reduce((sum, point) => sum + point.net, 0);
  return (
    <Card data-testid={`revenue-${currency}`}>
      <div className="flex items-start justify-between gap-4">
        <div>
          <CardTitle>{t("report.revenue", { currency })}</CardTitle>
          <p className="mt-2 text-2xl font-semibold" data-testid="revenue-total">
            {formatMoney(total, currency, i18n.language)}
          </p>
        </div>
        <Button type="button" size="sm" variant="outline" aria-pressed={asTable} onClick={() => setAsTable(!asTable)}>
          {t("report.asTable")}
        </Button>
      </div>
      <div className="mt-4">
        {asTable ? (
          <RevenueTable currency={currency} points={points} />
        ) : (
          <RevenueColumns currency={currency} points={points} />
        )}
      </div>
    </Card>
  );
}

function RevenueColumns({ currency, points }: { currency: string; points: RevenuePoint[] }) {
  const { t, i18n } = useTranslation();
  const [active, setActive] = useState<number | null>(null);
  const [stop, setStop] = useState(points.length - 1);
  const list = useRef<HTMLUListElement>(null);
  const locale = i18n.language;
  const ticks = niceTicks(points.map((point) => point.net));
  const low = ticks[0] ?? 0;
  const span = (ticks.at(-1) ?? 1) - low;
  const fromBottom = (value: number) => ((value - low) / span) * 100;
  const compact = new Intl.NumberFormat(locale, { notation: "compact" });
  const tabStop = Math.min(stop, points.length - 1);
  const shown = active === null ? undefined : points[active];

  function onKeyDown(event: KeyboardEvent, index: number) {
    const next = moveTo(event.key, index, points.length);
    if (next !== undefined) {
      event.preventDefault();
      setStop(next);
      list.current?.querySelectorAll("button")[next]?.focus();
    }
  }

  return (
    <div className="flex gap-2">
      <div aria-hidden="true" className="relative h-48 w-14 text-right text-xs text-muted-foreground tabular-nums">
        {ticks.map((tick) => (
          <span key={tick} className="absolute right-0 translate-y-1/2" style={{ bottom: `${fromBottom(tick)}%` }}>
            {compact.format(tick)}
          </span>
        ))}
      </div>
      <div className="min-w-0 flex-1">
        <div className="relative h-48">
          {ticks.map((tick) => (
            <div
              key={tick}
              aria-hidden="true"
              className={cn("absolute inset-x-0 border-t", tick === 0 ? "border-ring" : "border-border")}
              style={{ bottom: `${fromBottom(tick)}%` }}
            />
          ))}
          <ul ref={list} aria-label={t("report.revenueDays", { currency })} className="absolute inset-0 flex">
            {points.map((point, index) => (
              <li key={point.day} className="h-full min-w-0 flex-1">
                <button
                  type="button"
                  tabIndex={index === tabStop ? 0 : -1}
                  aria-label={t("report.revenueDay", {
                    day: formatUtcDay(point.day, locale),
                    net: formatMoney(point.net, currency, locale),
                    captured: formatCount(point.captured, locale),
                    refunded: formatCount(point.refunded, locale),
                  })}
                  className="group relative block h-full w-full focus-visible:outline-none"
                  onPointerEnter={() => setActive(index)}
                  onPointerLeave={() => setActive(null)}
                  onFocus={() => {
                    setStop(index);
                    setActive(index);
                  }}
                  onBlur={() => setActive(null)}
                  onKeyDown={(event) => onKeyDown(event, index)}
                >
                  <span
                    className={cn(
                      "absolute left-1/2 w-[calc(100%-2px)] max-w-6 -translate-x-1/2 bg-chart group-hover:opacity-80 group-focus-visible:ring-2 group-focus-visible:ring-foreground",
                      point.net < 0 ? "rounded-b" : "rounded-t",
                    )}
                    style={{
                      bottom: `${fromBottom(Math.min(0, point.net))}%`,
                      height: `${(Math.abs(point.net) / span) * 100}%`,
                    }}
                  />
                </button>
              </li>
            ))}
          </ul>
          {shown && active !== null ? (
            <div
              data-testid="revenue-tooltip"
              aria-hidden="true"
              className="pointer-events-none absolute top-0 z-10 whitespace-nowrap rounded-md border border-border bg-card px-3 py-2 text-xs shadow-md"
              style={{
                left: `${((active + 0.5) / points.length) * 100}%`,
                transform: tooltipShift(active, points.length),
              }}
            >
              <p className="text-sm font-semibold">{formatMoney(shown.net, currency, locale)}</p>
              <p className="text-muted-foreground">{formatUtcDay(shown.day, locale)}</p>
              <p className="text-muted-foreground">
                {t("report.payments", { captured: shown.captured, refunded: shown.refunded })}
              </p>
            </div>
          ) : null}
        </div>
        <div aria-hidden="true" className="mt-2 flex justify-between text-xs text-muted-foreground">
          <span>{formatUtcDay(points[0]?.day ?? "", locale)}</span>
          <span>{formatUtcDay(points.at(-1)?.day ?? "", locale)}</span>
        </div>
      </div>
    </div>
  );
}

function RevenueTable({ currency, points }: { currency: string; points: RevenuePoint[] }) {
  const { t, i18n } = useTranslation();
  return (
    <table className="w-full text-sm tabular-nums">
      <caption className="sr-only">{t("report.revenueDays", { currency })}</caption>
      <thead>
        <tr className="border-b border-border text-right">
          <th scope="col" className="py-1 text-left">
            {t("report.day")}
          </th>
          <th scope="col">{t("report.net")}</th>
          <th scope="col">{t("report.captured")}</th>
          <th scope="col">{t("report.refunded")}</th>
        </tr>
      </thead>
      <tbody>
        {points.map((point) => (
          <tr key={point.day} className="border-b border-border text-right">
            <th scope="row" className="py-1 text-left font-normal">
              {formatUtcDay(point.day, i18n.language)}
            </th>
            <td>{formatMoney(point.net, currency, i18n.language)}</td>
            <td>{formatCount(point.captured, i18n.language)}</td>
            <td>{formatCount(point.refunded, i18n.language)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
