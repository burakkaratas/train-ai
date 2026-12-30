import type { TFunction } from "i18next";
import { formatMoney } from "./format.ts";

/** Bir plan sürümünün koşulları (ADR-0103); iki uygulama da aynı sözlerle anlatır. */
export interface PlanTerms {
  amount: number;
  currency: string;
  periodMonths: number;
  discountPercent: number;
  earlyAccessHours: number;
  maxOpenHolds?: number | null;
}

/** "₺149,90 / 1 ay". */
export function describeFee(terms: PlanTerms, t: TFunction, locale: string): string {
  return t("plan.fee", { price: formatMoney(terms.amount, terms.currency, locale), months: terms.periodMonths });
}

/** Avantajlar, satır satır; vermediği yazılmaz. */
export function describePerks(terms: PlanTerms, t: TFunction): string[] {
  return [
    ...(terms.discountPercent > 0 ? [t("plan.discount", { percent: terms.discountPercent })] : []),
    ...(terms.earlyAccessHours > 0 ? [t("plan.earlyAccess", { hours: terms.earlyAccessHours })] : []),
    ...(terms.maxOpenHolds ? [t("plan.maxOpenHolds", { holds: terms.maxOpenHolds })] : []),
  ];
}
