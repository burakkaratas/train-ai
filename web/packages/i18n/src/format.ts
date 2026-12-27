/** Sayı, para ve tarih tarayıcının `Intl` desteğiyle, kullanıcının dilinde (ADR-0095); saat dilimi tarayıcının. */

export function formatMoney(amount: number, currency: string, locale: string): string {
  return new Intl.NumberFormat(locale, { style: "currency", currency }).format(amount);
}

export function formatDateTime(iso: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "short" }).format(new Date(iso));
}

export function formatTime(date: Date, locale: string): string {
  return new Intl.DateTimeFormat(locale, { timeStyle: "short" }).format(date);
}

/** `YYYY-MM-DD` (yerel gün) → uzun tarih. */
export function formatDay(day: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: "full" }).format(dayStart(day));
}

/** Yerel saat dilimine göre `YYYY-MM-DD`. */
export function localDay(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/** Yerel gece yarısı. */
export function dayStart(day: string): Date {
  const [year, month, date] = day.split("-").map(Number);
  return new Date(year ?? 1970, (month ?? 1) - 1, date ?? 1, 0, 0, 0, 0);
}

/** Kalan süre `mm:ss`; geçmişse `00:00`. */
export function formatCountdown(expiresAt: string, now: Date): string {
  const left = Math.max(0, Math.floor((new Date(expiresAt).getTime() - now.getTime()) / 1000));
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${pad(Math.floor(left / 60))}:${pad(left % 60)}`;
}

/** Raporun günü (`YYYY-MM-DD`, UTC, ADR-0078) → kısa tarih; saat dilimi kaydırmasın diye UTC'de biçimlenir. */
export function formatUtcDay(day: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeZone: "UTC" }).format(new Date(`${day}T00:00:00Z`));
}

/** `asOf` anı: tarih ve saniyesiyle saat, UTC (ADR-0078: "veri hh:mm:ss UTC itibarıyla"). */
export function formatUtcInstant(iso: string, locale: string): string {
  return new Intl.DateTimeFormat(locale, { dateStyle: "medium", timeStyle: "medium", timeZone: "UTC" }).format(
    new Date(iso),
  );
}

export function formatPercent(ratio: number, locale: string): string {
  return new Intl.NumberFormat(locale, { style: "percent", maximumFractionDigits: 1 }).format(ratio);
}

export function formatCount(value: number, locale: string): string {
  return new Intl.NumberFormat(locale).format(value);
}
