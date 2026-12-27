/** Rapor dönemi (ADR-0098): son N gün, bugün dahil. Günler UTC, reporting-service'in günüyle aynı (ADR-0078). */

export const PERIODS = [7, 30, 90] as const;
export type Period = (typeof PERIODS)[number];
export const DEFAULT_PERIOD: Period = 30;

export interface ReportSearch {
  days?: Period;
}

/** Bilinmeyen dönem sessizce düşer; varsayılan URL'ye yazılmaz. */
export function validateReportSearch(search: Record<string, unknown>): ReportSearch {
  const days = PERIODS.find((period) => period === Number(search.days));
  return days && days !== DEFAULT_PERIOD ? { days } : {};
}

const DAY_MS = 24 * 60 * 60_000;

export interface DayRange {
  /** İlk gün, dahil (`YYYY-MM-DD`). */
  from: string;
  /** Son gün, hariç. */
  to: string;
}

export function lastDays(days: number, now: Date): DayRange {
  const today = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
  const iso = (ms: number) => new Date(ms).toISOString().slice(0, 10);
  return { from: iso(today - (days - 1) * DAY_MS), to: iso(today + DAY_MS) };
}

/** Aralıktaki bütün günler: raporda olmayan gün grafikte sıfırdır, atlanmaz. */
export function daysOf({ from, to }: DayRange): string[] {
  const days: string[] = [];
  for (let ms = Date.parse(from); ms < Date.parse(to); ms += DAY_MS) {
    days.push(new Date(ms).toISOString().slice(0, 10));
  }
  return days;
}
